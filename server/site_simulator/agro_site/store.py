import sqlite3
from contextlib import closing, contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path

from .models import Reading, Scenario
from .event_engine import EventEngine
from .push_store import PushStore
from .access_store import SiteAccessStore
from .restore_guard import restore_pending


def utc_text(value: datetime) -> str:
    if value.tzinfo is None:
        raise ValueError("Telemetry timestamps must be timezone-aware")
    return value.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


class TelemetryStore:
    @classmethod
    def for_operator(cls,path):
        if not path.exists():
            return cls(path)
        with closing(sqlite3.connect(path.as_uri()+"?mode=ro",uri=True)) as db:
            settings=dict(db.execute("SELECT name,value FROM settings"))
        # Operator commands do not initialize or reinterpret a device event policy.
        return cls(path,settings.get("telemetry_source","simulator"),settings.get("pico_board"),settings.get("pico_archive"),operator=True)

    def __init__(self, path: Path, source="simulator", board_id=None, archive_id=None, policy=None, operator=False):
        self.path = path
        if source not in ("simulator","device","fixture"):
            raise ValueError("Unknown telemetry source")
        if source!="simulator" and (not board_id or not archive_id):
            raise ValueError("Device identity is required")
        self.source, self.board_id, self.archive_id = source, board_id, archive_id
        self.policy = policy
        if policy is not None and (source == "simulator" or policy.board_id != board_id):
            raise ValueError("Event policy source/board mismatch")
        self.event_engine = EventEngine() if source == "simulator" else EventEngine(rule.rule() for rule in policy.rules) if policy else EventEngine(())
        from .device_events import DeviceEvents
        device_id = ("pico-" if source == "device" else "pico-fixture-") + (board_id or "")
        self.device_events = DeviceEvents(device_id,policy) if policy else None
        path.parent.mkdir(parents=True, exist_ok=True)
        with self.connect() as connection:
            existing = connection.execute("SELECT 1 FROM sqlite_master WHERE type='table'").fetchone() is not None
            if existing:
                settings = dict(connection.execute("SELECT name,value FROM settings"))
                if settings.get("telemetry_source","simulator") != source:
                    raise ValueError("Database source mismatch; use a separate database")
                if source != "simulator" and (settings.get("pico_board") != board_id or settings.get("pico_archive") != archive_id):
                    raise ValueError("Database board/archive mismatch")
                if source != "simulator" and not operator and settings.get("device_policy") not in (None,policy.fingerprint if policy else "disabled"):
                    raise ValueError("Device policy is pinned; use a separate API database for changed rules")
            connection.execute("PRAGMA journal_mode=WAL")
            connection.executescript("""
                CREATE TABLE IF NOT EXISTS settings (name TEXT PRIMARY KEY, value TEXT NOT NULL);
                INSERT OR IGNORE INTO settings VALUES ('scenario', 'normal');
                CREATE TABLE IF NOT EXISTS current_readings (
                    sensor_id TEXT PRIMARY KEY, payload TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS measurements (
                    sensor_id TEXT NOT NULL, zone_id TEXT NOT NULL,
                    measured_at TEXT NOT NULL, payload TEXT NOT NULL,
                    PRIMARY KEY(sensor_id, zone_id, measured_at)
                );
                CREATE INDEX IF NOT EXISTS history_window ON measurements(zone_id, measured_at);
            """)
            self.event_engine.create_tables(connection)
            PushStore.create_tables(connection)
            SiteAccessStore.create_tables(connection)
            connection.execute("INSERT OR IGNORE INTO settings VALUES ('telemetry_source',?)",(source,))
            if source != "simulator":
                if not board_id or not archive_id:
                    raise ValueError("Device identity is required")
                connection.execute("INSERT OR IGNORE INTO settings VALUES ('pico_board',?)",(board_id,))
                connection.execute("INSERT OR IGNORE INTO settings VALUES ('pico_archive',?)",(archive_id,))
                connection.execute("INSERT OR IGNORE INTO settings VALUES ('pico_cursor','0')")
                if not operator:
                    connection.execute("INSERT OR IGNORE INTO settings VALUES ('device_policy',?)",(policy.fingerprint if policy else "disabled",))
                    delivery_allowed = source == "device" and policy and policy.push_enabled and not restore_pending(connection)
                    connection.execute("INSERT OR REPLACE INTO settings VALUES ('device_push_enabled',?)",("1" if delivery_allowed else "0",))
                    if not delivery_allowed:
                        connection.execute("UPDATE push_outbox SET state='cancelled' WHERE state IN ('pending','inflight')")

    @contextmanager
    def connect(self):
        connection = sqlite3.connect(self.path, timeout=5.0)
        try:
            with connection:
                yield connection
        finally:
            connection.close()

    def scenario(self) -> Scenario:
        with self.connect() as connection:
            return Scenario(connection.execute("SELECT value FROM settings WHERE name='scenario'").fetchone()[0])

    def set_scenario(self, scenario: Scenario):
        if self.source != "simulator":
            raise ValueError("Scenario control is only allowed for the simulator")
        with self.connect() as connection:
            connection.execute("UPDATE settings SET value=? WHERE name='scenario'", (scenario.value,))

    def write(self, readings: list[Reading], now: datetime):
        if self.source != "simulator":
            raise ValueError("Simulator writer cannot write a device database")
        with self.connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            for reading in readings:
                payload = reading.model_dump_json()
                connection.execute("INSERT OR REPLACE INTO current_readings VALUES (?, ?)", (reading.sensor_id, payload))
                if reading.measured_at is not None and reading.value is not None:
                    connection.execute("INSERT OR REPLACE INTO measurements VALUES (?, ?, ?, ?)",
                                       (reading.sensor_id, reading.zone_id, utc_text(reading.measured_at), payload))
            connection.execute("DELETE FROM measurements WHERE measured_at < ?", (utc_text(now - timedelta(days=7)),))
            self.event_engine.apply(connection, readings, now)

    def device_cursor(self):
        with self.connect() as db:
            return int(db.execute("SELECT value FROM settings WHERE name='pico_cursor'").fetchone()[0])

    def ingest_device(self, frames, now, unavailable=False, check_connection=True):
        if self.source == "simulator":
            raise ValueError("Device writer cannot write a simulator database")
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            cursor=int(db.execute("SELECT value FROM settings WHERE name='pico_cursor'").fetchone()[0])
            previous=db.execute("SELECT value FROM settings WHERE name='pico_received'").fetchone()
            last=datetime.fromisoformat(previous[0]) if previous else None
            for position,received,readings in frames:
                if position<=cursor:
                    continue
                if received>now or last is not None and received<last:
                    raise ValueError("Future/backwards acquisition time")
                for reading in readings:
                    payload=reading.model_dump_json()
                    db.execute("INSERT OR REPLACE INTO current_readings VALUES (?,?)",(reading.sensor_id,payload))
                    if reading.value is not None:
                        db.execute("INSERT OR REPLACE INTO measurements VALUES (?,?,?,?)",
                            (reading.sensor_id,reading.zone_id,utc_text(received),payload))
                if self.device_events:
                    self.event_engine.apply(db,self.device_events.readings_for_rules(readings),now)
                    if check_connection and timedelta(0) <= now-received <= timedelta(seconds=15):
                        self.device_events.observe(db,now,received,unavailable=unavailable)
                db.execute("INSERT OR REPLACE INTO settings VALUES ('pico_received',?)",(received.isoformat(),))
                last=received
                cursor=position
            db.execute("UPDATE settings SET value=? WHERE name='pico_cursor'",(str(cursor),))
            db.execute("DELETE FROM measurements WHERE measured_at < ?",(utc_text(now-timedelta(days=7)),))
            if self.device_events:
                self.event_engine.tick(db,now,force_unknown=unavailable)
                if check_connection:
                    self.device_events.observe(db,now,last,unavailable=unavailable)

    def device_received(self):
        with self.connect() as db:
            row=db.execute("SELECT value FROM settings WHERE name='pico_received'").fetchone()
        return datetime.fromisoformat(row[0]) if row else None

    def tick(self, now: datetime, force_unknown: bool = False):
        with self.connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            self.event_engine.tick(connection, now, force_unknown)

    def events(self, zone_id: str, now: datetime, limit: int = 50, force_unknown: bool = False):
        with self.connect() as connection:
            return self.event_engine.read(connection, zone_id, now, limit, force_unknown)

    def frame(self, now: datetime, hours: int = 24) -> tuple[Scenario, list[Reading], list[Reading]]:
        if not 1 <= hours <= 168:
            raise ValueError("History window must be between 1 and 168 hours")
        bucket_seconds = 300 if hours <= 24 else 1800
        # The scenario, latest readings and history belong to one SQLite read transaction.
        with self.connect() as connection:
            connection.execute("BEGIN")
            scenario = Scenario(connection.execute("SELECT value FROM settings WHERE name='scenario'").fetchone()[0])
            readings = [Reading.model_validate_json(row[0]) for row in
                        connection.execute("SELECT payload FROM current_readings ORDER BY sensor_id")]
            # Reduce in SQLite before decoding: a week of five-second raw readings can
            # contain hundreds of thousands of rows, but the API needs only real bucket endpoints.
            history = [Reading.model_validate_json(row[0]) for row in connection.execute("""
                WITH ranked AS (
                    SELECT payload, ROW_NUMBER() OVER (
                        PARTITION BY json_extract(payload, '$.metric'), CAST(strftime('%s', measured_at) AS INTEGER) / ?
                        ORDER BY measured_at DESC, sensor_id DESC
                    ) AS position FROM measurements
                    WHERE zone_id=? AND measured_at BETWEEN ? AND ?
                ) SELECT payload FROM ranked WHERE position=1
            """, (bucket_seconds, "zone-1", utc_text(now - timedelta(hours=hours)), utc_text(now)))]
        # Latest actual sample, not average/interpolation; empty buckets remain empty.
        return scenario, readings, sorted(history, key=lambda item: (item.measured_at, item.metric))
