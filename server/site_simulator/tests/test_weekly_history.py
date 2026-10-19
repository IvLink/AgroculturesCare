"""Weekly history uses real samples, bounded UTC buckets, and additive v1 metadata."""
from datetime import datetime, timedelta, timezone
import pytest
from auth_support import AuthorizedTestClient as TestClient
from agro_site.app import create_app
from agro_site.models import Reading, Scenario
from agro_site.store import TelemetryStore, utc_text

NOW = datetime(2026, 10, 15, 12, 17, 43, 321000, tzinfo=timezone.utc)
METRICS = ("air_temperature", "air_humidity", "soil_temperature", "soil_moisture")
URL = "/api/v1/zones/zone-1"

class NoNetworkSender:
    def send(self, *args, **kwargs):
        raise AssertionError("History tests must not send push notifications")

def reading(at, value=21.0, metric="air_temperature", sensor=None, zone="zone-1"):
    return Reading(sensor_id=sensor or f"sensor-{metric}", zone_id=zone, metric=metric,
        unit="celsius" if "temperature" in metric else "percent", value=value,
        measured_at=at, quality="current")

def insert_samples(store, samples):
    with store.connect() as connection:
        connection.executemany("INSERT INTO measurements(sensor_id, zone_id, measured_at, payload) VALUES (?, ?, ?, ?)",
            [(item.sensor_id, item.zone_id, utc_text(item.measured_at), item.model_dump_json()) for item in samples])

def as_json(samples):
    return [item.model_dump(mode="json") for item in samples]

@pytest.fixture
def store(tmp_path):
    return TelemetryStore(tmp_path / "weekly.sqlite3")

@pytest.fixture
def running(tmp_path):
    application = create_app(tmp_path / "weekly-api.sqlite3", interval=1_000_000,
        clock=lambda: NOW, push_sender=NoNetworkSender())
    with TestClient(application) as client:
        store = application.state.store
        with store.connect() as connection:
            connection.execute("DELETE FROM measurements")
        yield client, store

def test_same_database_day_excludes_six_day_sample_week_includes_it(running):
    client, store = running
    old = reading(NOW - timedelta(days=6), 6.0)
    recent = reading(NOW - timedelta(hours=2), 22.0)
    insert_samples(store, [old, recent])
    current = client.get(f"{URL}/current").json()
    for hours, expected in ((24, [recent]), (168, [old, recent])):
        response = client.get(f"{URL}/snapshot", params={"hours": hours})
        assert response.status_code == 200
        frame = response.json()
        assert frame["schema_version"] == 1 and frame["origin"] == "simulator"
        assert frame["scenario"] == "normal"
        assert frame["generated_at"] == NOW.isoformat().replace("+00:00", "Z")
        assert frame["zone"]["id"] == "zone-1" and frame["device"]["id"] == "simulator-1"
        assert frame["readings"] == current
        assert frame["history"] == as_json(expected)
        history = client.get(f"{URL}/history", params={"hours": hours})
        assert history.status_code == 200 and history.json() == frame["history"]
    default = client.get(f"{URL}/snapshot").json()
    assert default["history_hours"] == 24 and default["history_bucket_seconds"] == 300
    assert default["history"] == as_json([recent])
    assert client.get(f"{URL}/history").json() == as_json([recent])
    assert client.get(f"{URL}/current").json() == current
    with store.connect() as connection:
        assert connection.execute("SELECT COUNT(*) FROM measurements").fetchone()[0] == 2

@pytest.mark.parametrize("hours", [1, 24, 168])
def test_inclusive_window_excludes_older_future_and_other_zone(store, hours):
    cutoff = NOW - timedelta(hours=hours)
    boundary, latest = reading(cutoff, 10.0), reading(NOW, 20.0, "air_humidity")
    insert_samples(store, [reading(cutoff-timedelta(milliseconds=1),99.0,"soil_temperature"),
        boundary, latest, reading(NOW+timedelta(milliseconds=1),99.0,"soil_moisture"),
        reading(NOW-timedelta(minutes=1),99.0,zone="other-zone")])
    assert store.frame(NOW, hours=hours) == (Scenario.NORMAL, [], [boundary, latest])

def test_store_default_remains_24_hours_with_three_part_tuple(store):
    recent = reading(NOW-timedelta(hours=1),0.0)
    insert_samples(store,[reading(NOW-timedelta(days=6)),recent])
    frame=store.frame(NOW)
    assert isinstance(frame,tuple) and len(frame)==3
    assert frame==store.frame(NOW,hours=24)==(Scenario.NORMAL,[],[recent])

@pytest.mark.parametrize("hours", [-1,0,169,1000])
def test_store_explicitly_rejects_invalid_window(store,hours):
    with pytest.raises(ValueError): store.frame(NOW,hours=hours)

def test_day_and_week_buckets_select_latest_real_value_per_metric(store):
    base=NOW.replace(hour=10,minute=0,second=0,microsecond=0)
    early=reading(base+timedelta(seconds=1),1.0)
    day_first=reading(base+timedelta(minutes=4,seconds=59,milliseconds=999),9.0)
    next_day=reading(base+timedelta(minutes=5),2.0)
    zero=reading(base+timedelta(minutes=29,seconds=59,milliseconds=999),0.0)
    humidity=reading(zero.measured_at,20.0,"air_humidity")
    next_week=reading(base+timedelta(minutes=30),3.0)
    tie=base+timedelta(minutes=30,seconds=45,milliseconds=123)
    loser,winner=reading(tie,10.0,sensor="sensor-a"),reading(tie,11.0,sensor="sensor-z")
    insert_samples(store,[winner,zero,early,humidity,next_week,next_day,loser,day_first])
    assert store.frame(NOW,24)[2]==[day_first,next_day,humidity,zero,winner]
    assert store.frame(NOW,168)[2]==[humidity,zero,winner]

@pytest.mark.parametrize("hours,bucket",[(1,300),(23,300),(24,300),(25,1800),(167,1800),(168,1800)])
def test_snapshot_metadata_matches_requested_window(running,hours,bucket):
    client,_=running
    response=client.get(f"{URL}/snapshot",params={"hours":hours})
    assert response.status_code==200
    frame=response.json()
    assert type(frame["history_hours"]) is int and frame["history_hours"]==hours
    assert type(frame["history_bucket_seconds"]) is int and frame["history_bucket_seconds"]==bucket

@pytest.mark.parametrize("endpoint",["snapshot","history"])
@pytest.mark.parametrize("hours",[1,24,25,168])
def test_http_accepts_valid_window_bounds(running,endpoint,hours):
    client,_=running
    assert client.get(f"{URL}/{endpoint}",params={"hours":hours}).status_code==200

@pytest.mark.parametrize("endpoint",["snapshot","history"])
@pytest.mark.parametrize("hours",[-1,0,169,"invalid","1.5"])
def test_http_rejects_invalid_windows(running,endpoint,hours):
    client,_=running
    assert client.get(f"{URL}/{endpoint}",params={"hours":hours}).status_code==422

@pytest.mark.parametrize("endpoint",["snapshot","history"])
def test_unknown_zone_is_forbidden_for_weekly_request(running,endpoint):
    client,_=running
    assert client.get(f"/api/v1/zones/unknown/{endpoint}",params={"hours":168}).status_code==403

def test_empty_week_does_not_synthesize_history(store):
    assert store.frame(NOW,168)==(Scenario.NORMAL,[],[])

def test_dense_week_is_bounded_without_decoding_all_raw_payloads(store,monkeypatch):
    samples=[reading(NOW-timedelta(days=7)+timedelta(minutes=5*index),float(index%100),metric)
        for index in range(7*24*12+1) for metric in METRICS]
    insert_samples(store,samples)
    expected={}
    for item in samples:
        at=item.measured_at
        bucket=at.replace(minute=30*(at.minute//30),second=0,microsecond=0)
        expected[item.metric,bucket]=item
    expected_history=sorted(expected.values(),key=lambda item:(item.measured_at,item.metric))
    decode=Reading.model_validate_json
    decoded=[]
    def counted_decode(cls,payload,*args,**kwargs):
        decoded.append(payload)
        return decode(payload,*args,**kwargs)
    monkeypatch.setattr(Reading,"model_validate_json",classmethod(counted_decode))
    history=store.frame(NOW,168)[2]
    assert history==expected_history and len(history)==1348
    assert len(decoded)<=1348,"Do not deserialize all 8068 raw readings"
    with store.connect() as connection:
        assert connection.execute("SELECT COUNT(*) FROM measurements").fetchone()[0]==len(samples)

def test_production_write_retains_exact_seven_day_boundary(store):
    boundary=reading(NOW-timedelta(days=7),6.0)
    recent=reading(NOW-timedelta(days=6),7.0)
    old=reading(boundary.measured_at-timedelta(milliseconds=1),8.0)
    insert_samples(store,[old,boundary,recent])
    current=reading(NOW,0.0)
    store.write([current],NOW)
    with store.connect() as connection:
        retained=connection.execute("SELECT measured_at FROM measurements ORDER BY measured_at").fetchall()
    assert retained==[(utc_text(item.measured_at),) for item in [boundary,recent,current]]
    assert store.frame(NOW,168)[2]==[boundary,recent,current]
    assert store.frame(NOW,24)[2]==[current]

def test_failed_write_rolls_back_retention_and_current_readings(store,monkeypatch):
    old=reading(NOW-timedelta(days=8),8.0)
    insert_samples(store,[old])
    def fail_apply(*args,**kwargs): raise RuntimeError("injected event transaction failure")
    monkeypatch.setattr(store.event_engine,"apply",fail_apply)
    with pytest.raises(RuntimeError,match="injected event transaction failure"):
        store.write([reading(NOW,0.0)],NOW)
    with store.connect() as connection:
        assert connection.execute("SELECT payload FROM measurements").fetchall()==[(old.model_dump_json(),)]
        assert connection.execute("SELECT COUNT(*) FROM current_readings").fetchone()[0]==0

def test_weekly_history_does_not_expand_event_recovery_window(running):
    client,store=running
    def episode(start,sensor,recover):
        for seconds in (0,15,30):
            at=start+timedelta(seconds=seconds)
            store.write([reading(at,31.0,sensor=sensor)],at)
        if recover:
            for seconds in (45,60):
                at=start+timedelta(seconds=seconds)
                store.write([reading(at,27.0,sensor=sensor)],at)
    episode(NOW-timedelta(days=2),"old-recovered",True)
    episode(NOW-timedelta(days=2),"old-active",False)
    episode(NOW-timedelta(hours=1),"recent-recovered",True)
    response=client.get(f"{URL}/events")
    assert response.status_code==200
    events=response.json()
    assert {(item["sensor_id"],item["state"]) for item in events}=={("old-active","active"),("recent-recovered","recovered")}
    for hours in (24,168):
        response=client.get(f"{URL}/snapshot",params={"hours":hours})
        assert response.status_code==200 and response.json()["events"]==events
