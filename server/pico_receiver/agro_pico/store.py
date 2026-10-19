"""Staging ONLY. Refuse any database not owned by this receiver, including the simulator DB."""
import json
import sqlite3
from uuid import uuid4
from contextlib import closing, contextmanager
from datetime import timedelta
from pathlib import Path
from .transport import Exchange, aware

APPLICATION_ID = 0x41475043


class PicoStore:
    def __init__(self, path: Path, *, mode: str):
        if mode not in ("hardware", "fixture"):
            raise ValueError("invalid_source_mode")
        self.path, self.mode = Path(path).resolve(), mode
        if self.path.exists() and self.path.stat().st_size:
            with closing(sqlite3.connect(self.path.as_uri() + "?mode=ro", uri=True)) as db:
                self._check(db)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self.connect() as db:
            self._check(db)
            db.execute("PRAGMA journal_mode=WAL")
            db.execute("BEGIN IMMEDIATE")
            db.execute(f"PRAGMA application_id={APPLICATION_ID}")
            db.execute("CREATE TABLE IF NOT EXISTS receiver_meta (id INTEGER PRIMARY KEY CHECK(id=1), version INTEGER NOT NULL, mode TEXT NOT NULL)")
            db.execute("INSERT OR IGNORE INTO receiver_meta(id,version,mode) VALUES (1,1,?)", (mode,))
            columns = {row[1] for row in db.execute("PRAGMA table_info(receiver_meta)")}
            if "archive_id" not in columns:
                db.execute("ALTER TABLE receiver_meta ADD COLUMN archive_id TEXT")
            db.execute("UPDATE receiver_meta SET version=2,archive_id=COALESCE(archive_id,?) WHERE id=1", (str(uuid4()),))
            db.execute("CREATE TABLE IF NOT EXISTS sessions (board_id TEXT, boot_id TEXT, sequence INTEGER NOT NULL, PRIMARY KEY(board_id,boot_id))")
            db.execute("""CREATE TABLE IF NOT EXISTS frames (id INTEGER PRIMARY KEY, board_id TEXT NOT NULL,
                boot_id TEXT NOT NULL, sequence INTEGER NOT NULL, requested_at TEXT NOT NULL, received_at TEXT NOT NULL,
                roundtrip_ms REAL NOT NULL, payload TEXT NOT NULL, UNIQUE(board_id,boot_id,sequence))""")

    def _check(self, db):
        tables = {row[0] for row in db.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        application = db.execute("PRAGMA application_id").fetchone()[0]
        if not tables and application == 0:
            return
        if application != APPLICATION_ID or tables != {"receiver_meta", "sessions", "frames"}:
            raise ValueError("foreign_database_refused")
        if db.execute("SELECT version,mode FROM receiver_meta WHERE id=1").fetchall() not in ([(1, self.mode)], [(2, self.mode)]):
            raise ValueError("receiver_schema_or_source_mismatch")

    @contextmanager
    def connect(self):
        db = sqlite3.connect(self.path, timeout=5)
        try:
            with db:
                yield db
        finally:
            db.close()

    def save(self, exchange: Exchange):
        aware(exchange.requested_at)
        aware(exchange.received_at)
        if (exchange.requested_at.utcoffset() != timedelta(0) or exchange.received_at.utcoffset() != timedelta(0)
                or exchange.received_at < exchange.requested_at
                or not 0 <= exchange.roundtrip_ms <= 3000
                or abs((exchange.received_at - exchange.requested_at).total_seconds() * 1000 - exchange.roundtrip_ms) > 500):
            raise ValueError("invalid_exchange_time")
        frame = exchange.sample
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            self._check(db)
            previous = db.execute("SELECT sequence FROM sessions WHERE board_id=? AND boot_id=?", (frame.board_id, frame.boot_id)).fetchone()
            if previous is not None and frame.sequence <= previous[0]:
                return False
            db.execute("INSERT INTO frames(board_id,boot_id,sequence,requested_at,received_at,roundtrip_ms,payload) VALUES (?,?,?,?,?,?,?)",
                (frame.board_id, frame.boot_id, frame.sequence, exchange.requested_at.isoformat(), exchange.received_at.isoformat(), exchange.roundtrip_ms, frame.payload))
            db.execute("INSERT OR REPLACE INTO sessions VALUES (?,?,?)", (frame.board_id, frame.boot_id, frame.sequence))
            db.execute("DELETE FROM frames WHERE received_at < ?", ((exchange.received_at - timedelta(days=7)).isoformat(),))
        return True

    def latest(self):
        with self.connect() as db:
            row = db.execute("SELECT received_at,payload FROM frames ORDER BY id DESC LIMIT 1").fetchone()
        return None if row is None else {"source": self.mode, "received_at": row[0], "sample": json.loads(row[1])}
