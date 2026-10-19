"""Per-device read access, independent of Firebase registration and push consent."""
import base64
import hashlib
import secrets
from datetime import timedelta


class AccessError(Exception):
    def __init__(self, code, status=400):
        self.code, self.status = code, status
        super().__init__(code)


class SiteAccessStore:
    def __init__(self, store):
        self.store = store

    @staticmethod
    def create_tables(db):
        db.executescript("""
            CREATE TABLE IF NOT EXISTS site_access_codes (
                digest TEXT PRIMARY KEY, zone_id TEXT NOT NULL, expires REAL NOT NULL);
            CREATE TABLE IF NOT EXISTS site_access_rate (
                id INTEGER PRIMARY KEY CHECK(id=1), started REAL NOT NULL, failures INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS site_access_devices (
                installation_id TEXT PRIMARY KEY, zone_id TEXT NOT NULL,
                credential_hash TEXT UNIQUE NOT NULL, revoked INTEGER NOT NULL, registered REAL NOT NULL);
        """)

    @staticmethod
    def digest(value):
        return hashlib.sha256(value.encode()).hexdigest()

    def create_code(self, zone_id, now):
        if zone_id != "zone-1":
            raise AccessError("unknown_zone", 404)
        code = base64.b32encode(secrets.token_bytes(5)).decode()
        with self.store.connect() as db:
            db.execute("DELETE FROM site_access_codes WHERE expires <= ?", (now.timestamp(),))
            db.execute("INSERT INTO site_access_codes VALUES (?,?,?)",
                       (self.digest(code), zone_id, (now + timedelta(minutes=5)).timestamp()))
        return code

    def pair(self, code, installation, now):
        error, result = None, None
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            rate = db.execute("SELECT started,failures FROM site_access_rate WHERE id=1").fetchone()
            if rate and now.timestamp() - rate[0] < 60 and rate[1] >= 10:
                error = AccessError("access_rate_limit", 429)
            else:
                row = db.execute("SELECT zone_id,expires FROM site_access_codes WHERE digest=?", (self.digest(code),)).fetchone()
                if row is None or row[1] <= now.timestamp():
                    started, failures = rate if rate and now.timestamp() - rate[0] < 60 else (now.timestamp(), 0)
                    db.execute("INSERT OR REPLACE INTO site_access_rate VALUES (1,?,?)", (started, failures + 1))
                    error = AccessError("invalid_access_code")
                else:
                    credential = secrets.token_urlsafe(32)
                    db.execute("DELETE FROM site_access_codes WHERE digest=?", (self.digest(code),))
                    db.execute("INSERT OR REPLACE INTO site_access_devices VALUES (?,?,?,0,?)",
                               (installation, row[0], self.digest(credential), now.timestamp()))
                    site = db.execute("SELECT value FROM settings WHERE name='site_id'").fetchone()[0]
                    result = {"installation_id": installation, "zone_id": row[0], "site_id": site, "credential": credential}
        if error:
            raise error
        return result

    def authorize(self, credential):
        with self.store.connect() as db:
            row = db.execute("SELECT installation_id,zone_id FROM site_access_devices WHERE credential_hash=? AND revoked=0",
                             (self.digest(credential),)).fetchone()
        if row is None:
            raise AccessError("site_access_required", 401)
        return {"installation_id": row[0], "zone_id": row[1]}

    def revoke(self, installation):
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            db.execute("UPDATE site_access_devices SET revoked=1 WHERE installation_id=?", (installation,))
            db.execute("UPDATE push_devices SET enabled=0,fid=NULL WHERE installation_id=?", (installation,))
            db.execute("UPDATE push_outbox SET state='cancelled' WHERE installation_id=? AND state IN ('pending','inflight')", (installation,))

    def devices(self):
        with self.store.connect() as db:
            return db.execute("SELECT installation_id,zone_id,revoked,registered FROM site_access_devices ORDER BY registered").fetchall()

    def disable_unenrolled_push(self):
        """Old FCM enrollment is not an API grant. Fail closed at the upgrade boundary."""
        with self.store.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            unauthorized = "SELECT installation_id FROM push_devices WHERE installation_id NOT IN (SELECT installation_id FROM site_access_devices WHERE revoked=0)"
            db.execute(f"UPDATE push_outbox SET state='cancelled' WHERE state IN ('pending','inflight') AND installation_id IN ({unauthorized})")
            db.execute(f"UPDATE push_devices SET enabled=0,fid=NULL WHERE installation_id IN ({unauthorized})")
