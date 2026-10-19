"""Durable USB availability episodes, separate from sensor thresholds and sample values."""
import json
from datetime import datetime, timedelta
from uuid import uuid4
from .event_engine import EventEngine
from .models import EventRecord


class DeviceEvents:
    def __init__(self, device_id, policy):
        self.device_id, self.policy = device_id, policy

    def readings_for_rules(self, readings):
        soil = next((rule for rule in self.policy.rules if rule.id == "dry_soil"), None)
        if soil is None:
            return readings
        return [reading.model_copy(update={"quality": "error", "value": None})
                if reading.metric == "soil_moisture" and (reading.dry_raw != soil.calibration.dry_raw or reading.wet_raw != soil.calibration.wet_raw)
                else reading for reading in readings]

    def observe(self, db, now, received, *, unavailable=False):
        rule = self.policy.usb
        if rule is None:
            return
        row = db.execute("SELECT value FROM settings WHERE name='usb_monitor'").fetchone()
        state = json.loads(row[0]) if row else {"started": now.isoformat(), "active": None, "recovery": None, "last": None}
        # Clock rollback is not continuity evidence and cannot recover an outage.
        last = datetime.fromisoformat(state["last"]) if state["last"] else None
        if last is not None and now < last:
            state["recovery"] = None
            self.save(db, state)
            return
        state["last"] = now.isoformat()
        baseline = max(received or datetime.fromisoformat(state["started"]), datetime.fromisoformat(state["started"]))
        boundary = baseline + timedelta(seconds=rule.timeout_seconds)
        fresh = not unavailable and received is not None and timedelta(0) <= now - received <= timedelta(seconds=15)
        if state["active"] is None:
            # A reader fault alone does not claim a USB fault before the receipt-age timeout.
            if not fresh and now >= boundary + timedelta(seconds=rule.activation_seconds):
                event = EventRecord(id=str(uuid4()), zone_id="zone-1", device_id=self.device_id,
                    sensor_id=self.device_id+"-usb", metric=None, unit=None, rule="usb_disconnected",
                    state="active", started_at=boundary, activated_at=now, last_measured_at=now,
                    last_value=None, threshold=None, recovery_threshold=None,
                    activation_seconds=rule.activation_seconds, recovery_seconds=rule.recovery_seconds)
                EventEngine.save_episode(db, event)
                state["active"] = event.id
        elif fresh:
            event = EventEngine.episode(db, state["active"])
            # Only distinct received frames advance recovery, never GET/timer ticks.
            previous = datetime.fromisoformat(state["recovery_last"]) if state.get("recovery_last") else None
            if previous is None or received > previous:
                if previous is None or received - previous > timedelta(seconds=15):
                    state["recovery"] = max(received,event.activated_at).isoformat()
                state["recovery_last"] = received.isoformat()
                event.last_measured_at = now
                if (received - datetime.fromisoformat(state["recovery"])).total_seconds() >= rule.recovery_seconds:
                    event.state, event.recovered_at = "recovered", now
                    state["active"] = state["recovery"] = state["recovery_last"] = None
                EventEngine.save_episode(db, event)
        else:
            state["recovery"] = state["recovery_last"] = None
            event = EventEngine.episode(db,state["active"])
            # For link events this field is an availability check time, never a sensor measurement.
            event.last_measured_at = now
            EventEngine.save_episode(db,event)
        self.save(db, state)

    @staticmethod
    def save(db, state):
        db.execute("INSERT OR REPLACE INTO settings VALUES ('usb_monitor',?)", (json.dumps(state),))
