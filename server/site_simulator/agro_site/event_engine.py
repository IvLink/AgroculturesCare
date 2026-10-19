"""Durable episodes driven only by distinct, fresh samples, never by API reads."""
import json
import math
from datetime import datetime, timedelta
from uuid import uuid4

from .event_rules import TEST_RULES
from .models import EventRecord
from .push_store import PushStore


class EventEngine:
    def __init__(self, rules=TEST_RULES):
        self.rules = tuple(rules)

    @staticmethod
    def create_tables(connection):
        connection.executescript("""
            CREATE TABLE IF NOT EXISTS event_rule_states (
                zone_id TEXT NOT NULL, device_id TEXT NOT NULL, sensor_id TEXT NOT NULL,
                rule TEXT NOT NULL, payload TEXT NOT NULL,
                PRIMARY KEY(zone_id, device_id, sensor_id, rule)
            );
            CREATE TABLE IF NOT EXISTS event_episodes (
                id TEXT PRIMARY KEY, zone_id TEXT NOT NULL, state TEXT NOT NULL,
                activated_at REAL NOT NULL, recovered_at REAL, payload TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS events_zone ON event_episodes(zone_id, state, activated_at);
        """)

    def apply(self, connection, readings, now):
        for reading in readings:
            for rule in self.rules:
                if reading.metric != rule.metric:
                    continue
                key = (reading.zone_id, reading.device_id, reading.sensor_id, rule.id)
                row = connection.execute("SELECT payload FROM event_rule_states WHERE zone_id=? AND device_id=? AND sensor_id=? AND rule=?", key).fetchone()
                state = json.loads(row[0]) if row else {"last_at": None, "pending": None, "recovery": None, "active_id": None, "quality": "unknown"}
                at = reading.measured_at
                valid = (reading.quality == "current" and reading.value is not None
                         and math.isfinite(reading.value) and at is not None and at.tzinfo is not None
                         and timedelta(0) <= now - at <= timedelta(seconds=rule.max_gap_seconds)
                         and reading.unit == rule.unit
                         and (reading.unit != "percent" or 0 <= reading.value <= 100))
                last = self.time(state["last_at"])
                if not valid:
                    self.invalidate(connection, state)
                    self.save_state(connection, key, state)
                    continue
                # A repeated or out-of-order sample provides no new continuity evidence.
                if last is not None and at <= last:
                    continue
                if last is None or at - last > timedelta(seconds=rule.max_gap_seconds):
                    state["pending"] = state["recovery"] = None
                state["last_at"], state["quality"] = at.isoformat(), "current"
                if state["active_id"] is not None:
                    event = self.episode(connection, state["active_id"])
                    event.last_measured_at, event.last_value, event.data_quality = at, reading.value, "current"
                    if rule.recovered(reading.value):
                        state["recovery"] = state["recovery"] or at.isoformat()
                        if (at - self.time(state["recovery"])).total_seconds() >= rule.recovery_seconds:
                            event.state, event.recovered_at = "recovered", at
                            state["active_id"] = state["recovery"] = state["pending"] = None
                    else:
                        state["recovery"] = None
                    self.save_episode(connection, event)
                elif rule.breached(reading.value):
                    state["pending"] = state["pending"] or at.isoformat()
                    start = self.time(state["pending"])
                    if (at - start).total_seconds() >= rule.activation_seconds:
                        event = EventRecord(id=str(uuid4()), zone_id=reading.zone_id, device_id=reading.device_id,
                                            sensor_id=reading.sensor_id, metric=reading.metric, unit=reading.unit,
                                            rule=rule.id, state="active", started_at=start, activated_at=at,
                                            last_measured_at=at, last_value=reading.value, threshold=rule.threshold,
                                            recovery_threshold=rule.recovery_threshold,
                                            activation_seconds=rule.activation_seconds, recovery_seconds=rule.recovery_seconds)
                        self.save_episode(connection, event)
                        state["active_id"], state["pending"] = event.id, None
                else:
                    state["pending"] = None
                self.save_state(connection, key, state)
        self.tick(connection, now)

    def tick(self, connection, now, force_unknown=False):
        rules = {rule.id: rule for rule in self.rules}
        for zone, device, sensor, rule_id, payload in connection.execute("SELECT zone_id,device_id,sensor_id,rule,payload FROM event_rule_states").fetchall():
            state = json.loads(payload)
            last = self.time(state["last_at"])
            rule = rules.get(rule_id)
            if rule is not None and last is not None and (force_unknown or now < last or now - last > timedelta(seconds=rule.max_gap_seconds)):
                self.invalidate(connection, state)
                self.save_state(connection, (zone, device, sensor, rule_id), state)
        connection.execute("DELETE FROM event_episodes WHERE state='recovered' AND recovered_at < ?",
                           ((now - timedelta(days=7)).timestamp(),))

    def read(self, connection, zone_id, now, limit=50, force_unknown=False):
        rows = connection.execute("""SELECT payload FROM event_episodes WHERE zone_id=?
            AND (state='active' OR recovered_at >= ?)
            ORDER BY (state='active') DESC, activated_at DESC, id DESC LIMIT ?""",
            (zone_id, (now - timedelta(hours=24)).timestamp(), limit)).fetchall()
        gaps = {rule.id: rule.max_gap_seconds for rule in self.rules}
        events = [EventRecord.model_validate_json(row[0]) for row in rows]
        # Availability can age while the worker is stopped; reads never advance durations or recover episodes.
        return [event.model_copy(update={"data_quality": "unknown"})
                if event.state == "active" and ((force_unknown and event.rule != "usb_disconnected") or now < event.last_measured_at or now - event.last_measured_at > timedelta(seconds=gaps.get(event.rule,15)))
                else event for event in events]

    def invalidate(self, connection, state):
        state["pending"] = state["recovery"] = None
        state["quality"] = "unknown"
        if state["active_id"] is not None:
            event = self.episode(connection, state["active_id"])
            event.data_quality = "unknown"
            self.save_episode(connection, event)

    @staticmethod
    def time(value):
        return datetime.fromisoformat(value) if value is not None else None

    @staticmethod
    def episode(connection, identifier):
        row = connection.execute("SELECT payload FROM event_episodes WHERE id=?", (identifier,)).fetchone()
        if row is None:
            raise ValueError("Active event state has no episode")
        return EventRecord.model_validate_json(row[0])

    @staticmethod
    def save_episode(connection, event):
        previous = connection.execute("SELECT state FROM event_episodes WHERE id=?", (event.id,)).fetchone()
        connection.execute("INSERT OR REPLACE INTO event_episodes VALUES (?, ?, ?, ?, ?, ?)",
                           (event.id, event.zone_id, event.state, event.activated_at.timestamp(),
                            event.recovered_at.timestamp() if event.recovered_at is not None else None, event.model_dump_json()))
        if previous is None or previous[0] != event.state:
            PushStore.enqueue(connection, event)

    @staticmethod
    def save_state(connection, key, state):
        connection.execute("INSERT OR REPLACE INTO event_rule_states VALUES (?, ?, ?, ?, ?)", (*key, json.dumps(state)))
