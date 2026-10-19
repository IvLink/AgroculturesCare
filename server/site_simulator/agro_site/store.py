import sqlite3
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path

from .models import Reading, Scenario
from .event_engine import EventEngine
from .push_store import PushStore
from .access_store import SiteAccessStore


def utc_text(value: datetime) -> str:
    if value.tzinfo is None:
        raise ValueError("Telemetry timestamps must be timezone-aware")
    return value.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


class TelemetryStore:
    def __init__(self, path: Path):
        self.path = path
        self.event_engine = EventEngine()
        path.parent.mkdir(parents=True, exist_ok=True)
        with self.connect() as connection:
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
        with self.connect() as connection:
            connection.execute("UPDATE settings SET value=? WHERE name='scenario'", (scenario.value,))

    def write(self, readings: list[Reading], now: datetime):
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
