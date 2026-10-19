"""Read-only, identity-pinned access for the API process. Never creates an acquisition DB."""
import sqlite3
from contextlib import closing, contextmanager
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path
from uuid import UUID
from .protocol import BOARD, load_json, parse_sample, require
from .store import APPLICATION_ID
from .transport import Exchange


@dataclass(frozen=True)
class ArchivedFrame:
    cursor: int
    exchange: Exchange


class PicoArchive:
    def __init__(self, path, *, mode, board_id):
        require(mode in ("hardware", "fixture") and bool(BOARD.fullmatch(board_id)), "archive_configuration")
        self.path, self.mode, self.board_id = Path(path).resolve(), mode, board_id
        self.archive_id = None
        with self.connect() as db:
            self.archive_id = self.check(db)

    @contextmanager
    def connect(self):
        with closing(sqlite3.connect(self.path.as_uri()+"?mode=ro", uri=True, timeout=5)) as db:
            db.execute("BEGIN")
            self.check(db)
            yield db

    def check(self, db):
        require(db.execute("PRAGMA application_id").fetchone()[0] == APPLICATION_ID, "foreign_archive")
        row = db.execute("SELECT version,mode,archive_id FROM receiver_meta WHERE id=1").fetchone()
        require(row is not None and row[:2] == (2,self.mode), "archive_source_or_version")
        identity = str(UUID(row[2]))
        require(self.archive_id in (None,identity), "archive_replaced")
        require(db.execute("SELECT 1 FROM sessions WHERE board_id<>? LIMIT 1",(self.board_id,)).fetchone() is None, "archive_board_mismatch")
        return identity

    def batch(self, after, limit=500):
        require(type(after) is int and after >= 0 and 1 <= limit <= 500, "archive_cursor")
        with self.connect() as db:
            rows = db.execute("SELECT id,board_id,boot_id,sequence,requested_at,received_at,roundtrip_ms,payload FROM frames WHERE id>? ORDER BY id LIMIT ?",(after,limit)).fetchall()
        result=[]
        for cursor,board,boot,sequence,requested,received,roundtrip,payload in rows:
            data=load_json(payload.encode())
            sample=parse_sample(payload.encode(),data.get("request_id",""),self.board_id)
            start,end=datetime.fromisoformat(requested),datetime.fromisoformat(received)
            require(board==sample.board_id and boot==sample.boot_id and sequence==sample.sequence, "archive_identity")
            require(start.utcoffset()==timedelta(0) and end.utcoffset()==timedelta(0)
                    and end>=start and 0<=roundtrip<=3000
                    and abs((end-start).total_seconds()*1000-roundtrip)<=500,"archive_time")
            result.append(ArchivedFrame(cursor,Exchange(sample,start,end,roundtrip)))
        return result
