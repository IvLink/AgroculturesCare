"""Software-only hardware-branch tests. No physical sensor/FCM traffic or production DB."""
import json
from datetime import timedelta
import pytest
from agro_pico.store import PicoStore
from agro_pico.protocol import parse_sample
from agro_pico.transport import Exchange
from agro_site.device_policy import DevicePolicy, load_policy
from agro_site.device_source import DeviceSource
from agro_site.store import TelemetryStore
from agro_site.app import create_app
from agro_site.push_store import PushStore
from agro_site.push_delivery import PushDelivery
from auth_support import AuthorizedTestClient, IID
from test_device_source import BASE, BOARD, NONCE, ROOT


def policy_data():
    # Test settings ONLY, not agronomic recommendations or real calibration.
    return {"version":1,"board_id":BOARD,"push_enabled":True,"rules":[
        {"id":"overheat","threshold":33.0,"recovery_threshold":29.0,"activation_seconds":20,"recovery_seconds":10},
        {"id":"dry_soil","threshold":17.0,"recovery_threshold":24.0,"activation_seconds":20,"recovery_seconds":10,
         "calibration":{"dry_raw":50000,"wet_raw":20000}}],
        "usb":{"timeout_seconds":15,"activation_seconds":20,"recovery_seconds":10}}


@pytest.fixture
def rig(tmp_path):
    acquisition=PicoStore(tmp_path/'hardware-acquisition.sqlite3',mode='hardware')
    source=DeviceSource(acquisition.path,BOARD,'device')
    policy=DevicePolicy.model_validate(policy_data())
    store=TelemetryStore(tmp_path/'hardware-api.sqlite3','device',BOARD,source.archive.archive_id,policy=policy)
    with store.connect() as db:
        db.execute("INSERT INTO push_devices VALUES ('test-phone','zone-1','test-credential','test-fid',1,?)",(BASE.timestamp(),))
    return acquisition,source,store,policy


def frame(rig,seconds,*,air=35,soil=None,wrong_calibration=False,sequence=None):
    acquisition,source,store,_=rig
    data=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
    data['sequence']=seconds if sequence is None else sequence
    data['readings']['air_temperature']['value']=air
    if air is None:
        data['readings']['air_temperature']['status']='error'
    if soil is not None:
        dry,wet=(60000,10000) if wrong_calibration else (50000,20000)
        raw=round(dry+(wet-dry)*soil/100)
        data['readings']['soil_moisture'].update(status='ok',value=soil,raw=raw,dry_raw=dry,wet_raw=wet)
    sample=parse_sample(json.dumps(data).encode(),NONCE,BOARD)
    at=BASE+timedelta(seconds=seconds)
    assert acquisition.save(Exchange(sample,at-timedelta(seconds=1),at,1000))
    source.sync(store,at)
    assert not source.failed
    return at


def events(rig,seconds):
    return rig[2].events('zone-1',BASE+timedelta(seconds=seconds))


def outbox(rig):
    with rig[2].connect() as db:
        return db.execute('SELECT event_id,phase,state FROM push_outbox ORDER BY created,id').fetchall()


def test_threshold_duration_hysteresis_and_recovery_enqueue_one_episode_per_phase(rig):
    for second in (0,5,10,15): frame(rig,second)
    assert events(rig,15)==[] and outbox(rig)==[]
    frame(rig,20)
    [event]=events(rig,20)
    assert event.rule=='overheat' and event.threshold==33 and event.recovery_threshold==29
    assert event.started_at==BASE and event.activated_at==BASE+timedelta(seconds=20)
    assert outbox(rig)==[(event.id,'active','pending')]
    for second in (25,30,35): frame(rig,second,air=31)  # Hysteresis band, not recovery.
    assert events(rig,35)[0].state=='active' and len(outbox(rig))==1
    for second in (40,45,50): frame(rig,second,air=28)
    [recovered]=events(rig,50)
    assert recovered.id==event.id and recovered.state=='recovered'
    assert recovered.recovered_at==BASE+timedelta(seconds=50)
    assert set((row[0],row[1]) for row in outbox(rig))=={(event.id,'active'),(event.id,'recovered')}


def test_uncalibrated_or_changed_calibration_cannot_activate_soil_alarm(rig):
    for second in (0,5,10,15,20,25): frame(rig,second,air=23)
    assert events(rig,25)==[]
    for second in (30,35,40,45,50,55): frame(rig,second,air=23,soil=10,wrong_calibration=True)
    assert events(rig,55)==[]
    for second in (60,65,70,75,80): frame(rig,second,air=23,soil=10)
    [event]=events(rig,80)
    assert event.rule=='dry_soil' and event.started_at==BASE+timedelta(seconds=60)
    frame(rig,85,air=23)
    [unknown]=events(rig,85)
    assert unknown.id==event.id and unknown.state=='active' and unknown.data_quality=='unknown'


def test_gap_resets_pending_threshold_instead_of_confirming_elapsed_wall_time(rig):
    frame(rig,0)
    frame(rig,10)
    frame(rig,30)
    assert events(rig,30)==[]
    for second in (35,40,45,50): frame(rig,second)
    assert events(rig,50)[0].started_at==BASE+timedelta(seconds=30)


def test_usb_outage_without_any_sample_has_grace_duration_and_no_fake_sensor_values(rig):
    _,source,store,_=rig
    source.sync(store,BASE)
    source.sync(store,BASE+timedelta(seconds=34))
    assert events(rig,34)==[]
    source.sync(store,BASE+timedelta(seconds=35))
    [event]=events(rig,35)
    assert event.rule=='usb_disconnected' and event.started_at==BASE+timedelta(seconds=15)
    assert event.metric is event.unit is event.last_value is event.threshold is None
    assert store.frame(BASE+timedelta(seconds=35))[1:]==([],[])
    for second in (36,50,100): source.sync(store,BASE+timedelta(seconds=second))
    assert len(outbox(rig))==1 and events(rig,100)[0].id==event.id


def test_usb_recovery_needs_distinct_continuous_frames_not_gets_or_worker_ticks(rig):
    _,source,store,_=rig
    frame(rig,0,air=23)
    source.sync(store,BASE+timedelta(seconds=35))
    [event]=events(rig,35)
    frame(rig,40,air=23)
    for second in (41,45,50):
        source.sync(store,BASE+timedelta(seconds=second))
        assert events(rig,second)[0].state=='active'
    frame(rig,55,air=23)
    [recovered]=events(rig,55)
    assert recovered.state=='recovered' and recovered.id==event.id
    assert recovered.recovered_at==BASE+timedelta(seconds=55)
    assert len(outbox(rig))==2


def test_delayed_fresh_frames_cannot_backdate_recovery_before_activation_duration(rig):
    acquisition,source,store,_=rig
    frame(rig,0,air=23)
    source.sync(store,BASE+timedelta(seconds=35))
    identifier=events(rig,35)[0].id
    template=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
    template['readings']['air_temperature']['value']=23
    for sequence,seconds in enumerate((30,35,40),start=1):
        template['sequence']=sequence
        at=BASE+timedelta(seconds=seconds)
        sample=parse_sample(json.dumps(template).encode(),NONCE,BOARD)
        acquisition.save(Exchange(sample,at-timedelta(seconds=1),at,1000))
    source.sync(store,BASE+timedelta(seconds=40))
    assert events(rig,40)[0].state=='active'
    frame(rig,45,air=23)
    [recovered]=events(rig,45)
    assert recovered.id==identifier and recovered.state=='recovered'
    assert recovered.recovered_at==BASE+timedelta(seconds=45)


def test_reader_fault_marks_threshold_unknown_without_inventing_normal_or_immediate_usb_outage(rig):
    acquisition,source,store,_=rig
    for second in (0,5,10,15,20): frame(rig,second)
    with acquisition.connect() as db: db.execute("UPDATE receiver_meta SET archive_id='invalid'")
    source.sync(store,BASE+timedelta(seconds=21))
    [event]=events(rig,21)
    assert event.rule=='overheat' and event.data_quality=='unknown'
    assert store.device_received()==BASE+timedelta(seconds=20)
    source.sync(store,BASE+timedelta(seconds=55))
    assert {event.rule for event in events(rig,55)}=={'overheat','usb_disconnected'}


def test_sensor_error_with_continuing_frames_is_unknown_not_recovery_or_usb_outage(rig):
    for second in (0,5,10,15,20): frame(rig,second)
    identifier=events(rig,20)[0].id
    for second in range(25,81,5): frame(rig,second,air=None)
    [event]=events(rig,80)
    assert event.id==identifier and event.rule=='overheat' and event.state=='active' and event.data_quality=='unknown'
    assert len(outbox(rig))==1


def test_old_import_batch_is_not_evidence_for_a_usb_outage_while_backlog_remains(rig):
    acquisition,source,store,_=rig
    source.sync(store,BASE)
    template=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
    template['readings']['air_temperature']['value']=23
    for sequence in range(501):
        template['sequence']=sequence
        at=BASE+timedelta(seconds=sequence*5)
        sample=parse_sample(json.dumps(template).encode(),NONCE,BOARD)
        acquisition.save(Exchange(sample,at-timedelta(seconds=1),at,1000))
    now=BASE+timedelta(seconds=2500)
    source.sync(store,now)
    assert store.device_cursor()==500 and events(rig,2500)==[] and outbox(rig)==[]
    source.sync(store,now)
    assert store.device_cursor()==501 and store.device_received()==now and events(rig,2500)==[]


def test_restart_preserves_active_ids_pending_duration_and_policy_identity(rig):
    _,source,store,policy=rig
    for second in (0,5,10): frame(rig,second)
    reopened=TelemetryStore(store.path,'device',BOARD,source.archive.archive_id,policy=policy)
    continued=(rig[0],source,reopened,policy)
    for second in (15,20): frame(continued,second)
    [event]=events(continued,20)
    source.sync(reopened,BASE+timedelta(seconds=55))
    before={event.rule:event.id for event in events(continued,55)}
    again=TelemetryStore(store.path,'device',BOARD,source.archive.archive_id,policy=policy)
    assert {event.rule:event.id for event in again.events('zone-1',BASE+timedelta(seconds=55))}==before
    assert before['overheat']==event.id
    changed_data=policy_data()
    changed_data['rules'][0]['threshold']=34.0
    changed=DevicePolicy.model_validate(changed_data)
    with pytest.raises(ValueError): TelemetryStore(store.path,'device',BOARD,source.archive.archive_id,policy=changed)
    with pytest.raises(ValueError): TelemetryStore(store.path,'device',BOARD,source.archive.archive_id)
    assert TelemetryStore.for_operator(store.path).source=='device'


def test_server_push_optout_cancels_queue_without_rewriting_policy_or_events(rig):
    _,source,store,policy=rig
    for second in (0,5,10,15,20): frame(rig,second)
    before=events(rig,20)
    disabled=policy.model_copy(update={'push_enabled':False})
    assert disabled.fingerprint==policy.fingerprint
    reopened=TelemetryStore(store.path,'device',BOARD,source.archive.archive_id,policy=disabled)
    assert reopened.events('zone-1',BASE+timedelta(seconds=20))==before
    assert outbox(rig)[0][2]=='cancelled'
    assert PushStore(reopened).claim(BASE+timedelta(seconds=20)) is None


def test_fake_delivery_uses_existing_outbox_and_never_calls_firebase(rig):
    class Sender:
        def __init__(self): self.sent=[]
        def send(self,fid,data): self.sent.append((fid,data))
    for second in (0,5,10,15,20): frame(rig,second)
    sender=Sender()
    delivery=PushDelivery(PushStore(rig[2]),sender,lambda:BASE+timedelta(seconds=20))
    assert delivery.step() and not delivery.step()
    [(fid,data)]=sender.sent
    assert fid=='test-fid' and data['rule']=='overheat' and data['phase']=='active'
    assert data['event_id']==events(rig,20)[0].id


def test_usb_recovery_gap_or_clock_rollback_cannot_close_episode(rig):
    _,source,store,_=rig
    frame(rig,0,air=23)
    source.sync(store,BASE+timedelta(seconds=35))
    identifier=events(rig,35)[0].id
    frame(rig,40,air=23)
    source.sync(store,BASE+timedelta(seconds=39))
    assert events(rig,40)[0].state=='active'
    frame(rig,60,air=23)  # Gap >15 s resets recovery.
    assert events(rig,60)[0].state=='active'
    frame(rig,65,air=23)
    frame(rig,70,air=23)
    recovered=events(rig,70)[0]
    assert recovered.id==identifier and recovered.state=='recovered'


def test_sensor_event_and_outbox_roll_back_with_failed_import(rig,monkeypatch):
    import sqlite3
    _,source,store,_=rig
    for second in (0,5,10,15): frame(rig,second)
    old_cursor,old_receipt=store.device_cursor(),store.device_received()
    def fail(*args): raise sqlite3.IntegrityError('test-only rollback')
    with monkeypatch.context() as patch:
        patch.setattr(store.event_engine,'save_episode',fail)
        # Construct next frame directly: frame() requires success, but here failure is intentional.
        acquisition=rig[0]
        data=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
        data['sequence']=20; data['readings']['air_temperature']['value']=35
        sample=parse_sample(json.dumps(data).encode(),NONCE,BOARD)
        at=BASE+timedelta(seconds=20)
        acquisition.save(Exchange(sample,at-timedelta(seconds=1),at,1000))
        source.sync(store,at)
    assert source.failed and store.device_cursor()==old_cursor and store.device_received()==old_receipt
    assert events(rig,20)==[] and outbox(rig)==[]


@pytest.mark.parametrize('change',[
    {'version':True},{'version':2},{'push_enabled':'true'},{'unexpected':1},
    {'rules':[],'usb':None},{'board_id':'not-a-board'},
    {'usb':{'timeout_seconds':1,'activation_seconds':20,'recovery_seconds':10}},
    {'rules':[{'id':'overheat','threshold':33,'recovery_threshold':33,'activation_seconds':20,'recovery_seconds':10}]},
    {'rules':[{'id':'dry_soil','threshold':17,'recovery_threshold':24,'activation_seconds':20,'recovery_seconds':10}]},
    {'rules':[{'id':'overheat','threshold':float('inf'),'recovery_threshold':29,'activation_seconds':20,'recovery_seconds':10}]},
])
def test_invalid_operator_policy_fails_closed_without_defaults(change):
    with pytest.raises(ValueError): DevicePolicy.model_validate({**policy_data(),**change})


def test_policy_loader_rejects_duplicate_keys_and_wrong_board(tmp_path):
    path=tmp_path/'rules.json'
    path.write_text(json.dumps(policy_data()))
    assert load_policy(path,BOARD).fingerprint==DevicePolicy.model_validate(policy_data()).fingerprint
    with pytest.raises(ValueError): load_policy(path,'f'*16)
    path.write_text('{"version":1,"version":1}')
    with pytest.raises(ValueError): load_policy(path,BOARD)


def test_api_fixture_policy_reports_events_but_cannot_initialize_real_fcm(tmp_path,monkeypatch):
    archive=PicoStore(tmp_path/'fixture-acquisition.sqlite3',mode='fixture')
    config=tmp_path/'rules.json'
    config.write_text(json.dumps(policy_data()))
    monkeypatch.setenv('GOOGLE_APPLICATION_CREDENTIALS','must-not-be-opened')
    clock=[BASE]
    app=create_app(tmp_path/'fixture-api.sqlite3',source='fixture',pico_database=archive.path,board_id=BOARD,
        allow_fixture_source=True,device_policy_file=config,clock=lambda:clock[0],interval=3600)
    with AuthorizedTestClient(app) as client:
        app.state.store.ingest_device([],BASE+timedelta(seconds=35))
        clock[0]=BASE+timedelta(seconds=35)
        response=client.get('/api/v1/zones/zone-1/snapshot')
        assert response.status_code==200
        frame=response.json()
        assert frame['events_configured'] and frame['connection']=='waiting'
        assert frame['events'][0]['rule']=='usb_disconnected' and frame['events'][0]['metric'] is None
        assert app.state.push_sender is None
        assert client.get('/api/v1/push/status').json()=={'configured':False}
        assert client.get('/api/v1/event-rules').json()['test_rules'] is False
        assert client.get('/docs').status_code==404
        assert client.post('/api/v1/simulator',json={'scenario':'hot_and_dry'}).status_code==404
        with app.state.store.connect() as db: assert db.execute('SELECT count(*) FROM push_outbox').fetchone()==(0,)


def test_hardware_branch_exposes_configured_events_and_keeps_read_access_after_push_optout(tmp_path):
    class FakeSender:
        def send(self,fid,data): pass  # No network/Firebase operation.
    acquisition=PicoStore(tmp_path/'hardware-acquisition.sqlite3',mode='hardware')
    config=tmp_path/'policy.json'
    config.write_text(json.dumps(policy_data()))
    clock=[BASE]
    app=create_app(tmp_path/'hardware-api.sqlite3',source='device',pico_database=acquisition.path,board_id=BOARD,
                   device_policy_file=config,clock=lambda:clock[0],interval=3600,push_sender=FakeSender())
    with AuthorizedTestClient(app) as client:
        assert client.get('/api/v1/push/status').json()=={'configured':True}
        registration=client.post('/api/v1/push/pair',json={'installation_id':IID,'fid':'a'*22})
        assert registration.status_code==200
        rig=(acquisition,DeviceSource(acquisition.path,BOARD,'device'),app.state.store,DevicePolicy.model_validate(policy_data()))
        for second in (0,5,10,15,20):
            clock[0]=frame(rig,second)
        response=client.get('/api/v1/zones/zone-1/snapshot')
        assert response.status_code==200
        result=response.json()
        assert result['origin']=='device' and result['events_configured']
        assert result['events'][0]['rule']=='overheat' and result['events'][0]['threshold']==33
        assert client.delete('/api/v1/push/registration').status_code==200
        assert client.get('/api/v1/zones/zone-1/snapshot').json()['readings']==result['readings']
        app.state.access_store.revoke(IID)
        assert client.get('/api/v1/zones/zone-1/snapshot').status_code==401
