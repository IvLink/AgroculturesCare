import base64
import hashlib
import json
import secrets
from uuid import uuid4
from datetime import timedelta
from .restore_guard import restore_pending


class PushError(Exception):
    def __init__(self, code, status=400):
        self.code, self.status = code, status
        super().__init__(code)


class PushStore:
    def __init__(self, store):
        self.store = store

    @staticmethod
    def create_tables(db):
        db.executescript("""
            CREATE TABLE IF NOT EXISTS push_codes (digest TEXT PRIMARY KEY, zone_id TEXT NOT NULL, expires REAL NOT NULL);
            CREATE TABLE IF NOT EXISTS push_pair_rate (id INTEGER PRIMARY KEY CHECK(id=1), started REAL NOT NULL, failures INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS push_devices (
                installation_id TEXT PRIMARY KEY, zone_id TEXT NOT NULL, credential_hash TEXT UNIQUE NOT NULL,
                fid TEXT, enabled INTEGER NOT NULL, registered REAL NOT NULL
            );
            CREATE TABLE IF NOT EXISTS push_outbox (
                id TEXT PRIMARY KEY, installation_id TEXT NOT NULL, event_id TEXT NOT NULL, phase TEXT NOT NULL,
                payload TEXT NOT NULL, state TEXT NOT NULL, attempts INTEGER NOT NULL DEFAULT 0,
                due REAL NOT NULL, created REAL NOT NULL, expires REAL NOT NULL, lease_until REAL, lease_id TEXT,
                error_code TEXT, UNIQUE(installation_id,event_id,phase)
            );
            CREATE INDEX IF NOT EXISTS push_due ON push_outbox(state,due);
        """)
        db.execute("INSERT OR IGNORE INTO settings(name,value) VALUES ('site_id',?)", (str(uuid4()),))

    @staticmethod
    def digest(value):
        return hashlib.sha256(value.encode()).hexdigest()

    def create_code(self, zone_id, now):
        if zone_id != "zone-1":
            raise PushError("unknown_zone", 404)
        code = base64.b32encode(secrets.token_bytes(5)).decode()
        with self.store.connect() as db:
            db.execute("DELETE FROM push_codes WHERE expires <= ?", (now.timestamp(),))
            db.execute("INSERT INTO push_codes VALUES (?, ?, ?)",
                       (self.digest(code), zone_id, (now + timedelta(minutes=5)).timestamp()))
        return code

    def pair(self, code, installation_id, fid, now):
        error, result = None, None
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            self.require_restore_review(db)
            rate = db.execute("SELECT started, failures FROM push_pair_rate WHERE id=1").fetchone()
            if rate and now.timestamp() - rate[0] < 60 and rate[1] >= 10:
                error = PushError("pairing_rate_limit", 429)
            else:
                row = db.execute("SELECT zone_id,expires FROM push_codes WHERE digest=?", (self.digest(code),)).fetchone()
                if row is None or row[1] <= now.timestamp():
                    started, count = rate if rate and now.timestamp() - rate[0] < 60 else (now.timestamp(), 0)
                    db.execute("INSERT OR REPLACE INTO push_pair_rate VALUES (1,?,?)", (started, count + 1))
                    error = PushError("invalid_pairing_code")
                else:
                    credential = secrets.token_urlsafe(32)
                    db.execute("DELETE FROM push_codes WHERE digest=?", (self.digest(code),))
                    self.supersede(db, installation_id, row[0], fid)
                    # Re-pairing requires a new administrator-issued code and revokes the old credential.
                    db.execute("UPDATE push_outbox SET state='cancelled' WHERE installation_id=? AND state IN ('pending','inflight')", (installation_id,))
                    db.execute("INSERT OR REPLACE INTO push_devices VALUES (?,?,?,?,1,?)",
                               (installation_id, row[0], self.digest(credential), fid, now.timestamp()))
                    site = db.execute("SELECT value FROM settings WHERE name='site_id'").fetchone()[0]
                    result = {"installation_id": installation_id, "zone_id": row[0], "credential": credential, "site_id": site}
        if error:
            raise error
        return result

    def update(self, credential, fid, now):
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            self.require_restore_review(db)
            row = self.authorize(db, credential)
            self.supersede(db, row[0], row[1], fid)
            db.execute("UPDATE push_devices SET fid=?, enabled=1, registered=? WHERE installation_id=?", (fid, now.timestamp(), row[0]))

    def register_access(self, installation, zone, credential, fid, now):
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            self.require_restore_review(db)
            if db.execute("SELECT 1 FROM site_access_devices WHERE installation_id=? AND zone_id=? AND credential_hash=? AND revoked=0",
                          (installation, zone, self.digest(credential))).fetchone() is None:
                raise PushError("site_access_required", 401)
            self.supersede(db, installation, zone, fid)
            db.execute("INSERT OR REPLACE INTO push_devices VALUES (?,?,?,?,1,?)",
                       (installation, zone, self.digest(credential), fid, now.timestamp()))

    def disable_access(self, installation):
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            db.execute("UPDATE push_devices SET enabled=0,fid=NULL WHERE installation_id=?", (installation,))
            db.execute("UPDATE push_outbox SET state='cancelled' WHERE installation_id=? AND state IN ('pending','inflight')", (installation,))

    def disable(self, credential):
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            row = self.authorize(db, credential)
            db.execute("UPDATE push_devices SET enabled=0, fid=NULL WHERE installation_id=?", (row[0],))
            db.execute("UPDATE push_outbox SET state='cancelled' WHERE installation_id=? AND state IN ('pending','inflight')", (row[0],))

    @classmethod
    def authorize(cls, db, credential):
        row = db.execute("SELECT installation_id,zone_id FROM push_devices WHERE credential_hash=?", (cls.digest(credential),)).fetchone()
        if row is None:
            raise PushError("invalid_binding", 401)
        return row

    @staticmethod
    def supersede(db, installation, zone, fid):
        # A repaired installation with the same FID must not leave a second subscription behind.
        db.execute("""UPDATE push_outbox SET state='cancelled' WHERE state IN ('pending','inflight')
            AND installation_id IN (SELECT installation_id FROM push_devices WHERE fid=? AND zone_id=? AND installation_id<>?)""", (fid, zone, installation))
        db.execute("UPDATE push_devices SET enabled=0,fid=NULL WHERE fid=? AND zone_id=? AND installation_id<>?", (fid, zone, installation))

    @staticmethod
    def require_restore_review(db):
        if restore_pending(db):
            raise PushError("restore_review_required", 503)

    @staticmethod
    def enqueue(db, event):
        if restore_pending(db):
            return
        source = db.execute("SELECT value FROM settings WHERE name='telemetry_source'").fetchone()
        if source and source[0] != "simulator":
            enabled = db.execute("SELECT value FROM settings WHERE name='device_push_enabled'").fetchone()
            if source[0] != "device" or enabled != ("1",):
                return
        occurred = event.activated_at if event.state == "active" else event.recovered_at
        data = {"event_id": event.id, "phase": event.state, "zone_id": event.zone_id, "rule": event.rule,
                "event_time": occurred.isoformat(), "version": "1"}
        data["site_id"] = db.execute("SELECT value FROM settings WHERE name='site_id'").fetchone()[0]
        for installation, in db.execute("SELECT installation_id FROM push_devices WHERE enabled=1 AND fid IS NOT NULL AND zone_id=?", (event.zone_id,)).fetchall():
            db.execute("INSERT OR IGNORE INTO push_outbox(id,installation_id,event_id,phase,payload,state,due,created,expires) VALUES (?,?,?,?,?,'pending',?,?,?)",
                       (f"{installation}:{event.id}:{event.state}", installation, event.id, event.state, json.dumps(data),
                        occurred.timestamp(), occurred.timestamp(), (occurred + timedelta(hours=24)).timestamp()))

    def claim(self, now):
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            if restore_pending(db):
                return None
            db.execute("DELETE FROM push_outbox WHERE created < ?", ((now - timedelta(days=7)).timestamp(),))
            db.execute("DELETE FROM push_codes WHERE expires <= ?", (now.timestamp(),))
            db.execute("UPDATE push_outbox SET state='expired' WHERE state IN ('pending','inflight') AND expires <= ?", (now.timestamp(),))
            rows = db.execute("""SELECT id,installation_id,event_id,phase,payload,attempts FROM push_outbox
                WHERE (state='pending' AND due <= ?) OR (state='inflight' AND lease_until <= ?)
                ORDER BY created,id""", (now.timestamp(), now.timestamp())).fetchall()
            for identifier, installation, episode, phase, payload, attempts in rows:
                device = db.execute("SELECT fid,enabled FROM push_devices WHERE installation_id=?", (installation,)).fetchone()
                event = db.execute("SELECT state FROM event_episodes WHERE id=?", (episode,)).fetchone()
                if not device or not device[1] or not device[0] or not event or (phase == "active" and event[0] == "recovered"):
                    db.execute("UPDATE push_outbox SET state='cancelled' WHERE id=?", (identifier,))
                    continue
                lease = secrets.token_hex(16)
                db.execute("UPDATE push_outbox SET state='inflight',attempts=attempts+1,lease_until=?,lease_id=? WHERE id=?",
                           ((now + timedelta(seconds=120)).timestamp(), lease, identifier))
                return {"id": identifier, "installation_id": installation, "fid": device[0], "data": json.loads(payload),
                        "lease_id": lease, "attempts": attempts + 1}
        return None

    def acknowledge(self, item):
        with self.store.connect() as db:
            db.execute("UPDATE push_outbox SET state='sent',error_code=NULL WHERE id=? AND state='inflight' AND lease_id=?", (item["id"], item["lease_id"]))

    def fail(self, item, now, invalid_fid=False):
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            current = db.execute("SELECT state,lease_id FROM push_outbox WHERE id=?", (item["id"],)).fetchone()
            if current != ("inflight", item["lease_id"]):
                return
            if invalid_fid:
                # A concurrently refreshed FID must not be disabled by a failure for its predecessor.
                device = db.execute("SELECT fid,enabled FROM push_devices WHERE installation_id=?", (item["installation_id"],)).fetchone()
                if device and device[1] and device[0] != item["fid"]:
                    invalid_fid = False
                else:
                    db.execute("UPDATE push_devices SET enabled=0,fid=NULL WHERE installation_id=? AND fid=?", (item["installation_id"], item["fid"]))
                    db.execute("UPDATE push_outbox SET state='cancelled',error_code='invalid_registration' WHERE installation_id=? AND id<>? AND state IN ('pending','inflight')",
                               (item["installation_id"], item["id"]))
            terminal = item["attempts"] >= 12 or invalid_fid
            db.execute("UPDATE push_outbox SET state=?,due=?,error_code=? WHERE id=?",
                       ("failed" if terminal else "pending", now.timestamp() + min(3600, 5 * 2 ** min(item["attempts"], 10)),
                        "invalid_registration" if invalid_fid else "delivery_unavailable", item["id"]))
