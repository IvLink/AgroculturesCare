"""QA-designed deterministic evidence; no sleeps, devices or real-time clocks."""
from datetime import datetime, timedelta, timezone
from uuid import UUID
import pytest
from auth_support import AuthorizedTestClient as TestClient
from agro_site.app import create_app
from agro_site.event_rules import TEST_RULES
from agro_site.models import Reading
from agro_site.store import TelemetryStore

BASE = datetime(2026, 10, 12, 12, tzinfo=timezone.utc)


def at(seconds):
    return BASE + timedelta(seconds=seconds)


def sample(seconds, value=30.0, metric="air_temperature", sensor="sensor-air_temperature", zone="zone-1", device="simulator-1",
           quality="current", measured="same", unit=None):
    return Reading(sensor_id=sensor, device_id=device, zone_id=zone, metric=metric,
                   unit=unit or ("percent" if metric == "soil_moisture" else "celsius"), value=value,
                   measured_at=at(seconds) if measured == "same" else (None if measured is None else at(measured)), quality=quality)


@pytest.fixture
def store(tmp_path):
    return TelemetryStore(tmp_path / "events.sqlite3")


def write(store, seconds, value=30.0, **kwargs):
    store.write([sample(seconds, value, **kwargs)], at(seconds))


def activate(store, start=0, value=30.0, **kwargs):
    for seconds in (start, start + 15, start + 30):
        write(store, seconds, value, **kwargs)


def events(store, seconds, zone="zone-1", **kwargs):
    return store.events(zone, at(seconds), **kwargs)


@pytest.mark.parametrize("metric,threshold,recovery,band,rule", [
    ("air_temperature", 30, 28, 29, "overheat"), ("soil_temperature", 10, 12, 11, "cold_soil"),
    ("soil_moisture", 20, 25, 22, "dry_soil"),
])
def test_exact_duration_hysteresis_recovery_and_new_episode(store, metric, threshold, recovery, band, rule):
    for seconds in (0, 15, 29):
        write(store, seconds, threshold, metric=metric)
    assert events(store, 29) == []
    write(store, 30, threshold, metric=metric)
    original, = events(store, 30)
    assert str(UUID(original.id)) == original.id
    assert (original.started_at, original.activated_at, original.last_measured_at) == (BASE, at(30), at(30))
    assert (original.rule, original.threshold, original.recovery_threshold, original.activation_seconds, original.recovery_seconds) == (rule, threshold, recovery, 30, 15)
    for seconds in (45, 60):
        write(store, seconds, band, metric=metric)
        assert events(store, seconds)[0].id == original.id and events(store, seconds)[0].state == "active"
    for seconds in (75, 89):
        write(store, seconds, recovery, metric=metric)
        assert events(store, seconds)[0].state == "active"
    write(store, 90, recovery, metric=metric)
    recovered, = events(store, 90)
    assert recovered == original.model_copy(update={"state": "recovered", "recovered_at": at(90), "last_measured_at": at(90), "last_value": recovery})
    activate(store, start=105, value=threshold, metric=metric)
    new, old = events(store, 135)
    assert new.id != original.id and new.state == "active" and old == recovered


@pytest.mark.parametrize("metric,value", [("air_temperature", 29.999), ("soil_temperature", 10.001), ("soil_moisture", 20.001)])
def test_outside_breach_boundary_does_not_activate(store, metric, value):
    for seconds in (0, 15, 30, 45):
        write(store, seconds, value, metric=metric)
    assert events(store, 45) == []


def test_short_spike_and_gap_reset_pending(store):
    write(store, 0)
    write(store, 15)
    write(store, 29, 29)
    for seconds in (30, 45, 61, 76, 90):
        write(store, seconds)
    assert events(store, 90) == []
    write(store, 91)
    event, = events(store, 91)
    assert (event.started_at, event.activated_at) == (at(61), at(91))


@pytest.mark.parametrize("quality,value,measured,unit", [
    ("stale", 35, "same", None), ("error", None, "same", None), ("not_installed", None, None, None),
    ("current", None, "same", None), ("current", 35, None, None), ("current", float("nan"), "same", None),
    ("current", float("inf"), "same", None), ("current", 35, 4.999999, None),
    ("current", 35, 20.000001, None), ("current", 35, "same", "percent"),
])
def test_invalid_evidence_resets_pending(store, quality, value, measured, unit):
    write(store, 0)
    write(store, 15)
    write(store, 20, value, quality=quality, measured=measured, unit=unit)
    for seconds in (25, 40, 54):
        write(store, seconds)
    assert events(store, 54) == []
    write(store, 55)
    assert events(store, 55)[0].started_at == at(25)


@pytest.mark.parametrize("quality,value,measured", [
    ("stale", 28, "same"), ("error", None, "same"), ("not_installed", None, None),
    ("current", None, "same"), ("current", float("nan"), "same"), ("current", 28, 45.000001),
])
def test_invalid_active_data_never_recovers_and_resets_recovery(store, quality, value, measured):
    activate(store)
    identifier = events(store, 30)[0].id
    write(store, 40, 28)
    write(store, 45, value, quality=quality, measured=measured)
    event, = events(store, 45)
    assert (event.id, event.state, event.data_quality, event.last_measured_at, event.recovered_at) == (identifier, "active", "unknown", at(40), None)
    write(store, 50, 28)
    write(store, 64, 28)
    assert events(store, 64)[0].state == "active"
    write(store, 65, 28)
    assert events(store, 65)[0].recovered_at == at(65)


def test_duplicates_and_old_samples_do_not_advance_or_replace_evidence(store):
    write(store, 0)
    write(store, 15)
    write(store, 20, measured=10)
    write(store, 25, measured=15)
    assert events(store, 25) == []
    write(store, 30)
    original, = events(store, 30)
    write(store, 31, 999, measured=20)
    write(store, 32, 28, measured=30)
    assert events(store, 32) == [original]


def test_tick_and_restart_preserve_active_and_reset_continuity(store):
    activate(store)
    original, = events(store, 30)
    write(store, 40, 28)
    store = TelemetryStore(store.path)
    store.tick(at(3600))
    unknown, = events(store, 3600)
    assert unknown.id == original.id and unknown.state == "active" and unknown.data_quality == "unknown"
    assert unknown.last_measured_at == at(40) and unknown.recovered_at is None
    write(store, 3600, 28)
    write(store, 3614, 28)
    assert events(store, 3614)[0].state == "active"
    write(store, 3615, 28)
    recovered, = events(store, 3615)
    assert recovered.id == original.id and recovered.recovered_at == at(3615)
    assert events(TelemetryStore(store.path), 3615) == [recovered]


def test_explicit_missing_frame_resets_pending_even_before_gap_deadline(store):
    write(store, 0)
    write(store, 15)
    store.tick(at(20), force_unknown=True)
    for seconds in (25, 40, 54):
        write(store, seconds)
    assert events(store, 54) == []
    write(store, 55)
    assert events(store, 55)[0].started_at == at(25)


def test_explicit_missing_frame_resets_recovery_without_closing_active(store):
    activate(store)
    identifier = events(store, 30)[0].id
    write(store, 40, 28)
    store.tick(at(45), force_unknown=True)
    assert events(store, 45)[0].data_quality == "unknown"
    write(store, 50, 28)
    write(store, 64, 28)
    assert events(store, 64)[0].state == "active"
    write(store, 65, 28)
    assert events(store, 65)[0].id == identifier and events(store, 65)[0].recovered_at == at(65)


def test_short_restart_preserves_pending_but_long_gap_resets(store):
    write(store, 0)
    write(store, 15)
    store = TelemetryStore(store.path)
    write(store, 30)
    assert events(store, 30)[0].activated_at == at(30)
    write(store, 40, 28)
    write(TelemetryStore(store.path), 55, 28)
    assert events(store, 55)[0].state == "recovered"
    write(store, 60)
    write(store, 75)
    store = TelemetryStore(store.path)
    for seconds in (3600, 3615, 3629):
        write(store, seconds)
    assert all(event.state == "recovered" for event in events(store, 3629))
    write(store, 3630)
    assert events(store, 3630)[0].started_at == at(3600)


@pytest.mark.parametrize("identity", [{"sensor": "other"}, {"zone": "zone-2"}, {"device": "other"}])
def test_identities_do_not_share_pending_evidence(store, identity):
    write(store, 0)
    write(store, 15)
    write(store, 30, **identity)
    assert events(store, 30) == events(store, 30, zone="zone-2") == []
    for seconds in (31, 46, 61):
        write(store, seconds)
    assert events(store, 61)[0].started_at == at(31)


def test_reads_do_not_mutate_state_or_recover_events(store):
    activate(store)
    before, = events(store, 30)
    with store.connect() as db:
        state = db.execute("SELECT * FROM event_rule_states").fetchall()
        episodes = db.execute("SELECT * FROM event_episodes").fetchall()
    for _ in range(3):
        assert events(store, 46) == [before.model_copy(update={"data_quality": "unknown"})]
    with store.connect() as db:
        assert db.execute("SELECT * FROM event_rule_states").fetchall() == state
        assert db.execute("SELECT * FROM event_episodes").fetchall() == episodes


def test_atomic_rollback_of_measurements_state_and_episode(store, monkeypatch):
    write(store, 0)
    write(store, 15)
    tables = ("current_readings", "measurements", "event_rule_states", "event_episodes")
    with store.connect() as db:
        before = {table: db.execute(f"SELECT * FROM {table}").fetchall() for table in tables}
    save = store.event_engine.save_episode
    def fail(db, event):
        save(db, event)
        raise RuntimeError("injected disk failure")
    with monkeypatch.context() as patch:
        patch.setattr(store.event_engine, "save_episode", fail)
        with pytest.raises(RuntimeError, match="injected disk failure"):
            write(store, 30)
    with store.connect() as db:
        assert {table: db.execute(f"SELECT * FROM {table}").fetchall() for table in tables} == before
    write(store, 30)
    assert len(events(store, 30)) == 1


def test_history_window_inclusive_active_never_expires(store):
    activate(store)
    write(store, 40, 28)
    write(store, 55, 28)
    activate(store, start=60, sensor="still-active")
    assert len(events(store, 55 + 86400)) == 2
    active, = events(store, 55 + 86400.000001)
    assert active.sensor_id == "still-active" and active.data_quality == "unknown"
    store.tick(at(10 * 86400))
    assert events(store, 10 * 86400) == [active]


def test_zero_valid_for_dry_soil_and_percent_bounds_invalid(store):
    activate(store, value=0, metric="soil_moisture")
    assert events(store, 30)[0].last_value == 0
    for seconds in (45, 60, 75):
        write(store, seconds, -0.01, metric="soil_moisture", sensor="invalid")
    assert len(events(store, 75)) == 1


@pytest.mark.parametrize("bad", [-0.001, 100.001, None, float("nan")])
def test_invalid_percent_cannot_recover_an_active_dry_soil_episode(store, bad):
    activate(store, value=0, metric="soil_moisture")
    identifier = events(store, 30)[0].id
    for seconds in (40, 55, 70):
        write(store, seconds, bad, metric="soil_moisture")
    event, = events(store, 70)
    assert (event.id, event.state, event.recovered_at, event.last_value, event.data_quality) == (identifier, "active", None, 0, "unknown")


def test_api_rules_events_missing_outage_and_gets_not_evidence(tmp_path):
    clock = [BASE]
    app = create_app(tmp_path / "api.sqlite3", interval=3600, clock=lambda: clock[0],
                     push_sender=object(), allow_simulator_control=True)
    with TestClient(app) as client:
        store = app.state.store
        rules = client.get("/api/v1/event-rules").json()
        assert rules["test_rules"] is True and len(rules["rules"]) == 3
        assert [(r["activation_seconds"], r["recovery_seconds"], r["max_gap_seconds"]) for r in rules["rules"]] == [(30, 15, 15)] * 3
        write(store, 0)
        clock[0] = at(30)
        assert client.get("/api/v1/zones/zone-1/events").json() == []
        for seconds in (60, 75, 90):
            write(store, seconds)
        clock[0] = at(90)
        event, = client.get("/api/v1/zones/zone-1/events").json()
        assert event["state"] == "active" and event["recovered_at"] is None
        assert client.get("/api/v1/zones/zone-1/snapshot").json()["events"] == [event]
        assert client.get("/api/v1/zones/wrong/events").status_code == 403
        for limit in (0, 101, "bad", "1.5"):
            assert client.get(f"/api/v1/zones/zone-1/events?limit={limit}").status_code == 422
        client.post("/api/v1/simulator", json={"scenario": "missing_data"})
        assert client.get("/api/v1/zones/zone-1/events").json() == [{**event, "data_quality": "unknown"}]
        client.post("/api/v1/simulator", json={"scenario": "connection_error"})
        assert client.get("/api/v1/zones/zone-1/events").status_code == 503
        assert client.get("/health").status_code == 200
