"""Read-only validation of a DEVICE/fixture SQLite pair. Never instantiate a writer store."""
import json
import hashlib
import math
import re
from datetime import datetime, timedelta
from uuid import UUID
from agro_pico.protocol import BOARD, RANGES, load_json, parse_sample
from agro_pico.store import APPLICATION_ID
from .models import Reading, EventRecord
from .store import utc_text

API_COLUMNS = {
    "settings": "name value",
    "current_readings": "sensor_id payload",
    "measurements": "sensor_id zone_id measured_at payload",
    "event_rule_states": "zone_id device_id sensor_id rule payload",
    "event_episodes": "id zone_id state activated_at recovered_at payload",
    "push_codes": "digest zone_id expires",
    "push_pair_rate": "id started failures",
    "push_devices": "installation_id zone_id credential_hash fid enabled registered",
    "push_outbox": "id installation_id event_id phase payload state attempts due created expires lease_until lease_id error_code",
    "site_access_codes": "digest zone_id expires",
    "site_access_rate": "id started failures",
    "site_access_devices": "installation_id zone_id credential_hash revoked registered",
}
PICO_COLUMNS = {
    "receiver_meta": "id version mode archive_id",
    "sessions": "board_id boot_id sequence",
    "frames": "id board_id boot_id sequence requested_at received_at roundtrip_ms payload",
}
HASH = re.compile(r"[0-9a-f]{64}\Z")


class BackupError(ValueError):
    """Messages are fixed operator-safe codes, never interpolated database values."""


def require(condition, reason):
    if not condition:
        raise BackupError(reason)


def strict_json(text):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, "duplicate_json_key")
            result[key] = value
        return result
    def invalid(value):
        raise ValueError("non_finite_json")
    return json.loads(text, object_pairs_hook=unique, parse_constant=invalid)


def utc(value):
    result = datetime.fromisoformat(value)
    require(result.utcoffset() == timedelta(0), "backup_time_must_be_utc")
    return result


def canonical_uuid(value):
    result = str(UUID(value))
    require(result == value, "noncanonical_identity")
    return result


def schema(db, columns, application_id):
    require(db.execute("PRAGMA application_id").fetchone()[0] == application_id, "foreign_database")
    require(db.execute("PRAGMA user_version").fetchone()[0] == 0, "unsupported_database_version")
    objects = db.execute("SELECT type,name,sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'").fetchall()
    require(not any(kind in ("trigger", "view") or "VIRTUAL TABLE" in (sql or "").upper() for kind, _, sql in objects), "unsupported_schema_objects")
    require({name for kind, name, _ in objects if kind == "table"} == set(columns), "unsupported_database_schema")
    for table, expected in columns.items():
        require([row[1] for row in db.execute(f'PRAGMA table_info("{table}")')] == expected.split(), "unsupported_table_columns")


def metadata(api, pico, source, board):
    require(source in ("device", "fixture") and isinstance(board, str) and bool(BOARD.fullmatch(board)), "explicit_source_board_required")
    schema(api, API_COLUMNS, 0)
    schema(pico, PICO_COLUMNS, APPLICATION_ID)
    require(not api.execute("SELECT 1 FROM settings WHERE typeof(name)<>'text' OR typeof(value)<>'text' OR length(name)>128 OR length(value)>8192 LIMIT 1").fetchone(), "oversize_or_invalid_settings")
    settings = dict(api.execute("SELECT name,value FROM settings"))
    require(settings.get("telemetry_source") == source and settings.get("pico_board") == board, "api_source_board_mismatch")
    archive = canonical_uuid(settings.get("pico_archive"))
    site = canonical_uuid(settings.get("site_id"))
    meta = pico.execute("SELECT id,version,mode,archive_id FROM receiver_meta").fetchall()
    require(meta == [(1, 2, "hardware" if source == "device" else "fixture", archive)], "acquisition_identity_mismatch")
    cursor = settings.get("pico_cursor", "")
    require(cursor.isascii() and cursor.isdigit() and str(int(cursor)) == cursor, "invalid_api_cursor")
    policy = settings.get("device_policy")
    require(policy == "disabled" or isinstance(policy, str) and bool(HASH.fullmatch(policy)), "missing_or_invalid_policy_identity")
    return {"source": source, "board_id": board, "archive_id": archive, "site_id": site,
            "policy_id": policy, "cursor": int(cursor)}, settings


def reading(payload, device):
    require(type(payload) is str and len(payload) <= 4096, "invalid_reading_payload")
    data = strict_json(payload)
    require(type(data) is dict and set(data) == set(Reading.model_fields), "reading_schema")
    require(data["value"] is None or type(data["value"]) in (int,float), "reading_numeric_type")
    require(all(data[field] is None or type(data[field]) is int for field in ("raw","dry_raw","wet_raw")), "reading_adc_type")
    value = Reading.model_validate(data)
    require(value.zone_id == "zone-1" and value.device_id == device and value.sensor_id == f"{device}-{value.metric}", "reading_identity")
    unit, low, high = RANGES[value.metric]
    require(value.unit == unit and value.measured_at is not None and value.measured_at.utcoffset() == timedelta(0), "reading_time_or_unit")
    if value.quality in ("current", "stale"):
        require(value.value is not None and math.isfinite(value.value) and low <= value.value <= high, "reading_range")
    else:
        require(value.quality in ("error", "uncalibrated") and value.value is None, "reading_quality")
    if value.metric != "soil_moisture":
        require(value.raw is value.dry_raw is value.wet_raw is None, "unexpected_adc_fields")
    elif value.value is not None:
        raw, dry, wet = value.raw, value.dry_raw, value.wet_raw
        require(raw is not None and 1 <= raw <= 65534 and dry is not None and wet is not None
                and 0 <= dry <= 65535 and 0 <= wet <= 65535 and abs(dry-wet) >= 1000, "invalid_calibration")
        require(abs(value.value - max(0, min(100, 100*(raw-dry)/(wet-dry)))) <= 0.011, "invalid_calibrated_value")
    else:
        require(value.dry_raw is value.wet_raw is None and (value.raw is None or 0 <= value.raw <= 65535), "invalid_raw")
        if value.quality == "uncalibrated":
            require(value.raw is not None and 1 <= value.raw <= 65534, "uncalibrated_raw_required")
    require(value.quality != "uncalibrated" or value.metric == "soil_moisture", "unexpected_uncalibrated_metric")
    return value


def validate_pair(api, pico, *, source, board, now, check=lambda: None):
    info, settings = metadata(api, pico, source, board)
    require(now.utcoffset() == timedelta(0), "backup_clock_must_be_utc")
    for db in (api, pico):
        check()
        require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)], "sqlite_integrity_failed")
        require(not db.execute("PRAGMA foreign_key_check").fetchall(), "sqlite_foreign_key_failed")
    for db,table,limit in ((pico,"frames",2048),(api,"current_readings",4096),(api,"measurements",4096),
                           (api,"event_episodes",8192),(api,"event_rule_states",2048),(api,"push_outbox",2048)):
        require(not db.execute(f'SELECT 1 FROM "{table}" WHERE typeof(payload)<>\'text\' OR length(payload)>? LIMIT 1',(limit,)).fetchone(), "oversize_or_invalid_payload")
    sessions = {}
    for target, boot, sequence in pico.execute("SELECT board_id,boot_id,sequence FROM sessions"):
        check()
        require(target == board and re.fullmatch(r"[0-9a-f]{32}", boot) and type(sequence) is int and 0 <= sequence <= 2**31-1, "invalid_sequence_ledger")
        sessions[boot] = sequence
    maxima, previous_at, previous_id, cursor_frame = {}, None, 0, None
    for position, target, boot, sequence, requested, received, elapsed, payload in pico.execute("SELECT id,board_id,boot_id,sequence,requested_at,received_at,roundtrip_ms,payload FROM frames ORDER BY id"):
        check()
        require(type(position) is int and position > previous_id and (previous_id == 0 or position == previous_id+1), "noncontiguous_acquisition_ids")
        data = load_json(payload.encode())
        sample = parse_sample(payload.encode(), data.get("request_id", ""), board)
        start, end = utc(requested), utc(received)
        require(target == sample.board_id and boot == sample.boot_id and sequence == sample.sequence, "frame_identity_mismatch")
        require(end >= start and end <= now and 0 <= elapsed <= 3000
                and abs((end-start).total_seconds()*1000-elapsed) <= 500, "frame_time_mismatch")
        require(previous_at is None or end >= previous_at, "backwards_acquisition_time")
        require(sequence > maxima.get(boot, -1) and sessions.get(boot, -1) >= sequence, "sequence_ledger_behind_frames")
        maxima[boot] = sequence
        previous_at, previous_id = end, position
        if position == info["cursor"]:
            cursor_frame = (end, data["readings"])
    require(all(sessions[boot] == sequence for boot, sequence in maxima.items()), "sequence_ledger_ahead_of_retained_session")
    require(info["cursor"] <= previous_id, "api_cursor_ahead_of_acquisition")
    require(info["cursor"] == 0 or cursor_frame is not None, "api_cursor_frame_not_retained")
    device = ("pico-" if source == "device" else "pico-fixture-") + board
    current = {}
    for sensor, payload in api.execute("SELECT sensor_id,payload FROM current_readings"):
        check()
        value = reading(payload, device)
        require(sensor == value.sensor_id and value.metric not in current, "duplicate_current_reading")
        current[value.metric] = value
    if info["cursor"] == 0:
        require(not current and "pico_received" not in settings, "empty_cursor_has_current_readings")
    else:
        received, values = cursor_frame
        require(set(current) == set(RANGES) and utc(settings.get("pico_received", "")) == received, "current_frame_receipt_mismatch")
        for metric, item in values.items():
            expected = Reading(sensor_id=f"{device}-{metric}",device_id=device,zone_id="zone-1",metric=metric,
                unit=item["unit"],value=item["value"],measured_at=received,
                quality={"ok":"current","error":"error","uncalibrated":"uncalibrated"}[item["status"]],
                raw=item.get("raw"),dry_raw=item.get("dry_raw"),wet_raw=item.get("wet_raw"))
            require(current[metric] == expected, "api_current_differs_from_cursor_frame")
    for sensor, zone, measured, payload in api.execute("SELECT sensor_id,zone_id,measured_at,payload FROM measurements"):
        check()
        value = reading(payload, device)
        require(sensor == value.sensor_id and zone == value.zone_id and value.value is not None
                and value.quality in ("current", "stale") and measured == utc_text(value.measured_at)
                and info["cursor"] > 0 and value.measured_at <= cursor_frame[0], "history_record_mismatch")
    validate_events(api, device, info, settings, now, check)
    validate_access_outbox(api, info, check)
    info.update(last_received_at=settings.get("pico_received"), acquisition_max_id=previous_id,
        api_counts={table:api.execute(f'SELECT count(*) FROM "{table}"').fetchone()[0] for table in API_COLUMNS},
        acquisition_counts={table:pico.execute(f'SELECT count(*) FROM "{table}"').fetchone()[0] for table in PICO_COLUMNS},
        api_content_hash=content_hash(api,API_COLUMNS,check), acquisition_content_hash=content_hash(pico,PICO_COLUMNS,check))
    return info


def content_hash(db, tables, check):
    digest=hashlib.sha256()
    for table in sorted(tables):
        digest.update((table+"\n").encode())
        for row in db.execute(f'SELECT rowid,* FROM "{table}" ORDER BY rowid'):
            check()
            digest.update(json.dumps(row,ensure_ascii=True,allow_nan=False,separators=(",",":")).encode()+b"\n")
    return digest.hexdigest()


def validate_events(api, device, info, settings, now, check):
    events = {}
    for identifier, zone, state, activated, recovered, payload in api.execute("SELECT id,zone_id,state,activated_at,recovered_at,payload FROM event_episodes"):
        check()
        require(type(payload) is str and len(payload) <= 8192, "invalid_event_payload")
        data = strict_json(payload)
        event = EventRecord.model_validate(data)
        require(identifier == event.id and zone == event.zone_id == "zone-1" and state == event.state
                and event.device_id == device and activated == event.activated_at.timestamp()
                and recovered == (event.recovered_at.timestamp() if event.recovered_at else None), "event_identity_mismatch")
        times = [event.started_at,event.activated_at,event.last_measured_at] + ([event.recovered_at] if event.recovered_at else [])
        require(all(value.utcoffset() == timedelta(0) and value <= now for value in times)
                and event.activation_seconds > 0 and event.recovery_seconds > 0
                and event.started_at + timedelta(seconds=event.activation_seconds) <= event.activated_at <= event.last_measured_at, "event_time_mismatch")
        require((event.state == "active") == (event.recovered_at is None), "event_state_mismatch")
        if event.recovered_at:
            require(event.recovered_at == event.last_measured_at and event.recovered_at >= event.activated_at+timedelta(seconds=event.recovery_seconds), "event_recovery_mismatch")
        if event.rule == "usb_disconnected":
            require(event.sensor_id == device+"-usb" and event.metric is event.unit is event.last_value is event.threshold is event.recovery_threshold is None, "usb_event_has_fake_measurement")
        else:
            metric = {"overheat":"air_temperature","cold_soil":"soil_temperature","dry_soil":"soil_moisture"}[event.rule]
            unit, low, high = RANGES[metric]
            require(event.metric == metric and event.sensor_id == f"{device}-{metric}" and event.unit == unit
                and all(value is not None and math.isfinite(value) and low <= value <= high for value in (event.last_value,event.threshold,event.recovery_threshold)), "event_value_mismatch")
            require(event.recovery_threshold < event.threshold if event.rule == "overheat" else event.recovery_threshold > event.threshold, "event_hysteresis_mismatch")
        events[identifier] = event
    for zone, target, sensor, rule, payload in api.execute("SELECT zone_id,device_id,sensor_id,rule,payload FROM event_rule_states"):
        check()
        state = strict_json(payload)
        require(zone == "zone-1" and target == device and rule in ("overheat","cold_soil","dry_soil"), "invalid_rule_state")
        metric={"overheat":"air_temperature","cold_soil":"soil_temperature","dry_soil":"soil_moisture"}[rule]
        require(sensor == f"{device}-{metric}" and set(state) == {"last_at","pending","recovery","active_id","quality"}, "invalid_rule_state_shape")
        for field in ("last_at","pending","recovery"):
            if state[field] is not None: require(utc(state[field]) <= now, "future_rule_state")
        if state["active_id"]:
            event=events.get(state["active_id"])
            require(event is not None and event.state == "active" and event.rule == rule and event.sensor_id == sensor, "orphan_active_rule")
    if "usb_monitor" in settings:
        state=strict_json(settings["usb_monitor"])
        require({"started","active","recovery","last"} <= set(state) <= {"started","active","recovery","last","recovery_last"}, "invalid_usb_monitor")
        for field in ("started","recovery","last","recovery_last"):
            if state.get(field) is not None: require(utc(state[field]) <= now, "future_usb_monitor")
        if state["active"]:
            event=events.get(state["active"])
            require(event is not None and event.rule == "usb_disconnected" and event.state == "active", "orphan_usb_monitor")
    if info["policy_id"] == "disabled":
        require(not events and not api.execute("SELECT 1 FROM event_rule_states LIMIT 1").fetchone() and "usb_monitor" not in settings, "events_without_policy")


def validate_access_outbox(api, info, check):
    devices = {}
    for installation, zone, credential, revoked, registered in api.execute("SELECT installation_id,zone_id,credential_hash,revoked,registered FROM site_access_devices"):
        check()
        require(zone == "zone-1" and bool(HASH.fullmatch(credential)) and revoked in (0,1) and math.isfinite(registered), "invalid_access_binding")
        devices[installation] = (credential,revoked)
    for installation, zone, credential, fid, enabled, registered in api.execute("SELECT installation_id,zone_id,credential_hash,fid,enabled,registered FROM push_devices"):
        check()
        require(zone == "zone-1" and bool(HASH.fullmatch(credential)) and enabled in (0,1) and math.isfinite(registered), "invalid_push_binding")
        if enabled:
            require(devices.get(installation) == (credential,0) and isinstance(fid,str) and re.fullmatch(r"[A-Za-z0-9_-]{22}",fid), "push_without_access")
    for table in ("site_access_codes","push_codes"):
        for digest,zone,expires in api.execute(f'SELECT digest,zone_id,expires FROM "{table}"'):
            check()
            require(isinstance(digest,str) and HASH.fullmatch(digest) and zone == "zone-1" and math.isfinite(expires), "invalid_pairing_code_record")
    for table in ("site_access_rate","push_pair_rate"):
        for identifier,started,failures in api.execute(f'SELECT id,started,failures FROM "{table}"'):
            require(identifier == 1 and math.isfinite(started) and type(failures) is int and failures >= 0, "invalid_pairing_rate")
    for identifier, installation, episode, phase, payload, state, attempts, due, created, expires, lease, lease_id, error in api.execute("SELECT * FROM push_outbox"):
        check()
        require(identifier == f"{installation}:{episode}:{phase}" and phase in ("active","recovered")
                and state in ("pending","inflight","sent","failed","cancelled","expired")
                and type(attempts) is int and attempts >= 0 and all(math.isfinite(value) for value in (due,created,expires)), "invalid_outbox_row")
        data=strict_json(payload)
        require(set(data) == {"event_id","phase","zone_id","rule","event_time","version","site_id"}
                and data["event_id"] == episode and data["phase"] == phase and data["zone_id"] == "zone-1"
                and data["site_id"] == info["site_id"] and data["version"] == "1"
                and data["rule"] in ("overheat","cold_soil","dry_soil","usb_disconnected"), "outbox_payload_mismatch")
        utc(data["event_time"])
        require(utc(data["event_time"]).timestamp() == created and expires == created+86400 and due >= created, "outbox_time_mismatch")
        if state in ("pending","inflight"):
            event=api.execute("SELECT payload FROM event_episodes WHERE id=?",(episode,)).fetchone()
            require(event is not None, "pending_delivery_without_episode")
            record=EventRecord.model_validate_json(event[0])
            require(record.rule == data["rule"], "pending_delivery_rule_mismatch")
            subscription=api.execute("SELECT credential_hash,enabled,fid FROM push_devices WHERE installation_id=?",(installation,)).fetchone()
            require(subscription is not None and subscription[1] == 1 and subscription[2] is not None
                    and devices.get(installation) == (subscription[0],0), "pending_delivery_without_access")
        if state == "inflight":
            require(lease is not None and math.isfinite(lease) and isinstance(lease_id,str), "invalid_outbox_lease")
