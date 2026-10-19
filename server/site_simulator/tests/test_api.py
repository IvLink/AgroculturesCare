from datetime import datetime, timedelta, timezone
from pathlib import Path
import sqlite3

import pytest
from auth_support import AuthorizedTestClient as TestClient

from agro_site.app import create_app
from agro_site.models import Reading, Scenario
from agro_site.simulator import simulate
from agro_site.store import TelemetryStore, utc_text


class Clock:
    def __init__(self):
        self.now = datetime(2026, 10, 11, 12, 0, tzinfo=timezone.utc)

    def __call__(self):
        return self.now


@pytest.fixture
def running(tmp_path):
    clock = Clock()
    application = create_app(tmp_path / "site.sqlite3", interval=3600, clock=clock,
                             push_sender=object(), allow_simulator_control=True)
    with TestClient(application) as client:
        yield client, clock, application.state.store


def snapshot(client, hours=24):
    response = client.get(f"/api/v1/zones/zone-1/snapshot?hours={hours}")
    assert response.status_code == 200
    return response.json()


def by_metric(frame):
    return {item["metric"]: item for item in frame["readings"]}


def instant(value):
    parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    assert parsed.utcoffset() == timedelta(0)
    return parsed


def scenario(client, name):
    response = client.post("/api/v1/simulator", json={"scenario": name})
    assert response.status_code == 200
    assert response.json() == {"scenario": name}


def test_contract_has_one_zone_four_distinct_sensors_and_utc_metadata(running):
    client, clock, _ = running
    assert client.get("/health").json() == {"status": "ok", "origin": "simulator", "schema_version": 1}
    assert client.get("/api/v1/zones").json() == [{"id": "zone-1", "name": "Грядка томатов"}]
    frame = snapshot(client)
    assert frame["schema_version"] == 1 and frame["origin"] == "simulator"
    assert instant(frame["generated_at"]) == clock.now
    assert len({item["sensor_id"] for item in frame["readings"]}) == 4
    assert set(by_metric(frame)) == {"air_temperature", "air_humidity", "soil_temperature", "soil_moisture"}
    for item in frame["readings"]:
        assert item["device_id"] == frame["device"]["id"] == "simulator-1"
        assert item["zone_id"] == frame["zone"]["id"] == "zone-1"
        assert instant(item["measured_at"]) == clock.now
        assert item["quality"] == "current"
        assert item["unit"] == ("celsius" if "temperature" in item["metric"] else "percent")
    assert len(frame["history"]) == 4


def test_reads_do_not_fabricate_new_measurements_or_backfill_history(running):
    client, clock, _ = running
    original = snapshot(client)
    clock.now += timedelta(seconds=30)
    next_frame = snapshot(client)
    assert next_frame["generated_at"] != original["generated_at"]
    assert next_frame["readings"] == original["readings"]
    assert next_frame["history"] == original["history"]
    assert client.get("/api/v1/zones/zone-1/current").json() == original["readings"]
    assert client.get("/api/v1/zones/zone-1/history").json() == original["history"]


def test_pc_scenario_changes_values_and_retains_previous_frames_in_sqlite(running):
    client, clock, _ = running
    original = snapshot(client)
    clock.now += timedelta(minutes=6)
    scenario(client, "hot_and_dry")
    hot = snapshot(client)
    metrics = by_metric(hot)
    assert hot["scenario"] == "hot_and_dry"
    assert metrics["air_temperature"]["value"] > 30
    assert metrics["air_humidity"]["value"] == 39
    assert metrics["soil_moisture"]["value"] == 18
    assert instant(metrics["air_temperature"]["measured_at"]) == clock.now
    assert all(item in hot["history"] for item in original["history"])


def test_stale_measurements_keep_original_past_time(running):
    client, clock, _ = running
    scenario(client, "stale")
    frame = snapshot(client)
    assert all(item["quality"] == "stale" for item in frame["readings"])
    assert all(instant(item["measured_at"]) == clock.now - timedelta(hours=5) for item in frame["readings"])


def test_missing_sensor_and_sensor_error_are_null_not_zero(running):
    client, _, _ = running
    scenario(client, "not_installed")
    soil = by_metric(snapshot(client))["soil_moisture"]
    assert (soil["value"], soil["measured_at"], soil["quality"]) == (None, None, "not_installed")
    scenario(client, "sensor_error")
    humidity = by_metric(snapshot(client))["air_humidity"]
    assert humidity["value"] is None and humidity["quality"] == "error"
    assert humidity["measured_at"] is not None


def test_zero_is_a_valid_measurement_in_current_and_history(running):
    client, clock, store = running
    readings = simulate(Scenario.NORMAL, clock.now)
    readings = [item.model_copy(update={"value": 0.0}) if item.metric == "soil_moisture" else item for item in readings]
    store.write(readings, clock.now)
    frame = snapshot(client)
    assert by_metric(frame)["soil_moisture"]["value"] == 0
    assert any(item["metric"] == "soil_moisture" and item["value"] == 0 for item in frame["history"])


def test_missing_data_never_changes_the_last_measurement_time(running):
    client, clock, _ = running
    original = by_metric(snapshot(client))
    scenario(client, "missing_data")
    clock.now += timedelta(minutes=20)
    previous = by_metric(snapshot(client))
    for metric, item in previous.items():
        assert item["value"] == original[metric]["value"]
        assert item["measured_at"] == original[metric]["measured_at"]
        assert item["quality"] == "stale"


def test_service_failure_returns_503_then_recovery_produces_fresh_frame(running):
    client, clock, _ = running
    original = snapshot(client)
    scenario(client, "connection_error")
    for path in ("snapshot", "current", "history"):
        assert client.get(f"/api/v1/zones/zone-1/{path}").status_code == 503
    assert client.get("/health").status_code == 200
    clock.now += timedelta(minutes=6)
    scenario(client, "normal")
    restored = snapshot(client)
    assert all(item["quality"] == "current" and instant(item["measured_at"]) == clock.now for item in restored["readings"])
    assert all(item in restored["history"] for item in original["history"])


def test_unknown_zone_bad_window_and_bad_controls_are_rejected(running):
    client, _, _ = running
    assert client.get("/api/v1/zones/wrong/snapshot").status_code == 403
    for hours in (0, 169, "invalid"):
        assert client.get(f"/api/v1/zones/zone-1/snapshot?hours={hours}").status_code == 422
    assert client.post("/api/v1/simulator", json={"scenario": "invalid"}).status_code == 422
    assert client.post("/api/v1/simulator", json={"scenario": "normal", "extra": "not allowed"}).status_code == 422


def test_database_history_and_scenario_survive_server_restart(tmp_path):
    clock = Clock()
    database = tmp_path / "persistent.sqlite3"
    with TestClient(create_app(database, interval=3600, clock=clock,
                              push_sender=object(), allow_simulator_control=True)) as client:
        scenario(client, "hot_and_dry")
        original = snapshot(client)
    clock.now += timedelta(minutes=6)
    with TestClient(create_app(database, interval=3600, clock=clock,
                              push_sender=object(), allow_simulator_control=True)) as reopened:
        restored = snapshot(reopened)
        assert restored["scenario"] == "hot_and_dry"
        assert all(item in restored["history"] for item in original["history"])


def test_history_inclusive_window_prunes_old_rows_and_deduplicates(tmp_path):
    store = TelemetryStore(tmp_path / "window.sqlite3")
    now = datetime(2026, 10, 11, 12, 0, tzinfo=timezone.utc)
    base = Reading(sensor_id="window", metric="air_temperature", unit="celsius", value=21,
                   measured_at=now, quality="current")
    for age in (timedelta(days=8), timedelta(hours=25), timedelta(hours=24), timedelta(minutes=1)):
        store.write([base.model_copy(update={"measured_at": now - age})], now)
    corrected = base.model_copy(update={"measured_at": now - timedelta(minutes=1), "value": 29})
    store.write([corrected, corrected], now)
    _, _, history = store.frame(now)
    assert [(item.measured_at, item.value) for item in history] == [(now - timedelta(hours=24), 21), (now - timedelta(minutes=1), 29)]
    with sqlite3.connect(store.path) as connection:
        assert connection.execute("SELECT count(*) FROM measurements").fetchone()[0] == 3


def test_naive_time_and_invalid_interval_are_not_accepted(tmp_path):
    with pytest.raises(ValueError):
        utc_text(datetime(2026, 10, 11))
    with pytest.raises(ValueError):
        create_app(tmp_path / "invalid.sqlite3", interval=0)
