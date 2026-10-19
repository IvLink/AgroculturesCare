import json
import sqlite3
from datetime import datetime, timedelta, timezone
from pathlib import Path
import pytest
from fastapi.testclient import TestClient
from auth_support import AuthorizedTestClient
from agro_pico.protocol import parse_sample
from agro_pico.store import PicoStore
from agro_pico.transport import Exchange
from agro_site.app import create_app
from agro_site.models import Scenario
from agro_site.store import TelemetryStore
from agro_site.device_source import DeviceSource

BASE=datetime(2026,10,19,12,tzinfo=timezone.utc)
BOARD='0011223344556677'
NONCE='a'*32
ROOT=Path(__file__).resolve().parents[3]


def save(store,sequence,at,*,calibrated=False,error=False,danger=False):
    data=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
    data['sequence']=sequence
    if calibrated:
        data['readings']['soil_moisture'].update(status='ok',raw=35000,dry_raw=50000,wet_raw=20000,value=50)
    if error:
        data['readings']['air_temperature'].update(status='error',value=None)
    if danger:
        data['readings']['air_temperature']['value']=45
        data['readings']['soil_temperature']['value']=-5
        data['readings']['soil_moisture'].update(raw=49000,value=3.33)
    sample=parse_sample(json.dumps(data).encode(),NONCE,BOARD)
    assert store.save(Exchange(sample,at-timedelta(seconds=1),at,1000))


@pytest.fixture
def rig(tmp_path):
    archive=PicoStore(tmp_path/'acquisition.sqlite3',mode='fixture')
    clock=[BASE]
    app=create_app(tmp_path/'api.sqlite3',clock=lambda:clock[0],interval=3600,source='fixture',
                   pico_database=archive.path,board_id=BOARD,allow_fixture_source=True)
    return archive,clock,app


def snapshot(client,hours=24):
    response=client.get('/api/v1/zones/zone-1/snapshot',params={'hours':hours})
    assert response.status_code==200
    return response.json()


def test_empty_receiver_is_waiting_not_demo_or_a_sensor_failure(rig):
    _,_,app=rig
    with AuthorizedTestClient(app) as client:
        frame=snapshot(client)
        assert frame['origin']=='fixture' and frame['device']['id']=='pico-fixture-'+BOARD
        assert frame['connection']=='waiting' and frame['last_received_at'] is None
        assert frame['timestamp_kind']=='host_received_utc' and not frame['events_configured']
        assert frame['history']==frame['events']==[]
        assert len(frame['readings'])==4
        assert all(row['quality']=='waiting' and row['value'] is None and row['measured_at'] is None for row in frame['readings'])


def test_uncalibrated_raw_is_not_a_percentage_and_auth_admin_guards_are_unchanged(rig):
    archive,clock,app=rig
    save(archive,0,BASE)
    with AuthorizedTestClient(app) as client:
        frame=snapshot(client,168)
        assert frame['connection']=='connected'
        assert frame['history_hours']==168 and frame['history_bucket_seconds']==1800
        soil=next(row for row in frame['readings'] if row['metric']=='soil_moisture')
        assert soil['quality']=='uncalibrated' and soil['value'] is None and soil['raw']==30000
        assert soil['measured_at']==BASE.isoformat().replace('+00:00','Z')
        assert len(frame['history'])==3 and all(row['metric']!='soil_moisture' for row in frame['history'])
        assert client.get('/api/v1/zones/other/snapshot').status_code==403
        assert client.get('/docs').status_code==404
        assert client.post('/api/v1/simulator',json={'scenario':'hot_and_dry'}).status_code==404
        credential=client.headers.pop('Authorization')
        assert client.get('/api/v1/zones/zone-1/snapshot').status_code==401
        client.headers['Authorization']=credential
        assert client.delete('/api/v1/push/registration').status_code==200
        assert snapshot(client)['connection']=='connected'


def test_no_new_frames_preserves_times_values_raw_and_graph_but_reports_usb_disconnected(rig):
    archive,clock,app=rig
    save(archive,0,BASE)
    with AuthorizedTestClient(app) as client:
        before=snapshot(client)
        clock[0]+=timedelta(seconds=16)
        after=snapshot(client)
        assert after['connection']=='disconnected' and after['last_received_at']==before['last_received_at']
        for old,new in zip(before['readings'],after['readings']):
            assert new['value']==old['value'] and new['measured_at']==old['measured_at'] and new['raw']==old['raw']
            assert new['quality']==('stale' if old['quality']=='current' else old['quality'])
        assert after['history']==before['history']
        assert app.state.store.device_cursor()==1


def test_calibration_and_sensor_error_are_independent_of_usb_connection(rig):
    archive,clock,app=rig
    save(archive,0,BASE,calibrated=True,error=True)
    with AuthorizedTestClient(app) as client:
        frame=snapshot(client)
        readings={r['metric']:r for r in frame['readings']}
        assert frame['connection']=='connected'
        assert readings['air_temperature']['quality']=='error' and readings['air_temperature']['value'] is None
        assert readings['soil_temperature']['value']==18.5
        assert readings['soil_moisture']['value']==50 and readings['soil_moisture']['raw']==35000


def test_importer_restart_does_not_resample_or_advance_receipt_time(rig):
    archive,clock,app=rig
    save(archive,0,BASE)
    with AuthorizedTestClient(app) as client:
        original=snapshot(client)
        path=app.state.store.path
    clock[0]+=timedelta(seconds=20)
    reopened=create_app(path,clock=lambda:clock[0],source='fixture',pico_database=archive.path,board_id=BOARD,allow_fixture_source=True)
    with AuthorizedTestClient(reopened) as client:
        frame=snapshot(client)
        assert frame['last_received_at']==original['last_received_at'] and frame['history']==original['history']
        assert frame['connection']=='disconnected'
        assert reopened.state.store.device_cursor()==1


def test_new_frames_after_gap_recover_without_creating_backfill(rig):
    archive,clock,app=rig
    save(archive,0,BASE)
    with AuthorizedTestClient(app) as client:
        old=snapshot(client)
    clock[0]+=timedelta(days=2)
    save(archive,1,clock[0],calibrated=True)
    reopened=create_app(app.state.store.path,clock=lambda:clock[0],source='fixture',pico_database=archive.path,board_id=BOARD,allow_fixture_source=True)
    with AuthorizedTestClient(reopened) as client:
        frame=snapshot(client,168)
        assert frame['connection']=='connected'
        assert len(frame['history'])==7
        assert set(r['measured_at'] for r in frame['history'])=={old['last_received_at'],frame['last_received_at']}


def test_fixture_cannot_be_opened_as_hardware_and_source_changes_do_not_touch_existing_database(rig):
    archive,clock,app=rig
    with pytest.raises(ValueError):
        with TestClient(create_app(archive.path.parent/'hardware.sqlite3',source='device',pico_database=archive.path,board_id=BOARD)):
            pass
    assert not (archive.path.parent/'hardware.sqlite3').exists()
    with AuthorizedTestClient(app):
        path=app.state.store.path
    before=path.read_bytes()
    with pytest.raises(ValueError): TelemetryStore(path)
    assert path.read_bytes()==before
    operator=TelemetryStore.for_operator(path.resolve())
    with pytest.raises(ValueError): operator.set_scenario(Scenario.HOT_AND_DRY)
    with pytest.raises(ValueError): operator.write([],BASE)


def test_hardware_source_does_not_inherit_simulator_test_alarms_or_fcm(tmp_path,monkeypatch):
    archive=PicoStore(tmp_path/'hardware-acquisition.sqlite3',mode='hardware')
    for seconds in (0,15,30):
        save(archive,seconds,BASE+timedelta(seconds=seconds),calibrated=True,danger=True)
    monkeypatch.setenv('GOOGLE_APPLICATION_CREDENTIALS','must-not-be-opened')
    app=create_app(tmp_path/'hardware-api.sqlite3',source='device',pico_database=archive.path,board_id=BOARD,
                   clock=lambda:BASE+timedelta(seconds=30))
    with AuthorizedTestClient(app) as client:
        frame=snapshot(client)
        assert frame['origin']=='device' and frame['device']['id']=='pico-'+BOARD
        assert not frame['events_configured'] and frame['events']==[]
        assert client.get('/api/v1/push/status').json()=={'configured':False}
        assert client.get('/api/v1/event-rules').json()['rules']==[]
        assert app.state.push_sender is None
        with app.state.store.connect() as db:
            assert db.execute('SELECT count(*) FROM push_outbox').fetchone()==(0,)
            assert db.execute('SELECT count(*) FROM event_episodes').fetchone()==(0,)


@pytest.mark.parametrize('source',['invalid','device','fixture'])
def test_incomplete_or_unknown_source_is_configuration_failure_not_fallback(source):
    with pytest.raises(ValueError): create_app(source=source)


def test_future_or_corrupted_acquisition_cannot_half_commit_or_renew_latest(rig):
    archive,clock,_=rig
    source=DeviceSource(archive.path,BOARD,'fixture')
    api=TelemetryStore(archive.path.parent/'atomic-api.sqlite3','fixture',BOARD,source.archive.archive_id)
    save(archive,0,BASE)
    source.sync(api,BASE)
    before=api.frame(BASE)
    save(archive,1,BASE+timedelta(seconds=10))
    source.sync(api,BASE)
    assert source.failed and api.device_cursor()==1 and api.frame(BASE)==before
    with archive.connect() as db:
        db.execute("UPDATE frames SET payload='broken' WHERE id=2")
    source.sync(api,BASE+timedelta(seconds=20))
    assert source.failed and api.device_cursor()==1 and api.device_received()==BASE
    assert api.frame(BASE)==before


def test_api_archive_identity_and_board_are_pinned_across_restart(rig):
    from uuid import uuid4
    archive,clock,app=rig
    with AuthorizedTestClient(app): pass
    with archive.connect() as db:
        db.execute('UPDATE receiver_meta SET archive_id=?',(str(uuid4()),))
    changed=create_app(app.state.store.path,source='fixture',pico_database=archive.path,board_id=BOARD,allow_fixture_source=True)
    with pytest.raises(ValueError):
        with TestClient(changed): pass
