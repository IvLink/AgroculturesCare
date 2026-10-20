"""Restore delivery isolation and edge cases. Uses only temporary software databases."""
import json
import sqlite3
from contextlib import closing
from datetime import timedelta
from types import SimpleNamespace
import pytest
from fastapi.testclient import TestClient
from agro_pico.store import PicoStore
from agro_site import backup
from agro_site.backup import create_backup, restore_backup, verify_backup, approve_restore
from agro_site.app import create_app
from agro_site.access_store import SiteAccessStore
from agro_site.push_store import PushStore, PushError
from agro_site.push_delivery import PushDelivery
from agro_site.device_source import DeviceSource
from agro_site.store import TelemetryStore
from agro_site.restore_guard import store_restore_pending
from test_backup import rig, save, restore, reopened, NOW, IID
from test_device_events import BASE, BOARD, frame
from test_device_source import ROOT


def test_restored_api_can_read_with_explicit_access_but_no_sender_or_background_registration(rig,monkeypatch):
    target,_=restore(rig,save(rig),preserve=True)
    monkeypatch.setenv('GOOGLE_APPLICATION_CREDENTIALS','must-not-be-read')
    import agro_site.app as module
    def forbidden(): pytest.fail('restore quarantine must not initialize Firebase')
    monkeypatch.setattr(module,'FcmSender',forbidden)
    app=create_app(target/'api.sqlite3',source='device',pico_database=target/'pico.sqlite3',board_id=BOARD,
        device_policy_file=target/'device-policy.json',clock=lambda:NOW,interval=3600)
    with TestClient(app,base_url='https://testserver') as client:
        auth={'Authorization':'Bearer '+rig.credential}
        snapshot=client.get('/api/v1/zones/zone-1/snapshot',headers=auth)
        assert snapshot.status_code==200
        assert snapshot.json()['last_received_at']==(BASE+timedelta(seconds=20)).isoformat().replace('+00:00','Z')
        assert client.get('/api/v1/push/status',headers=auth).json()=={'configured':False}
        response=client.put('/api/v1/push/registration',json={'fid':'b'*22},headers=auth)
        assert response.status_code==503 and response.json()['detail']['code']=='restore_review_required'
        assert client.get('/api/v1/zones/zone-1/snapshot').status_code==401
        assert client.get('/docs',headers=auth).status_code==404
        assert client.post('/api/v1/simulator',json={'scenario':'hot_and_dry'},headers=auth).status_code==404
        assert app.state.push_sender is None


def test_even_true_policy_and_injected_sender_cannot_bypass_restore_review(rig):
    target,_=restore(rig,save(rig),preserve=True)
    policy=target/'device-policy.json'
    data=json.loads(policy.read_text()); data['push_enabled']=True
    policy.write_text(json.dumps(data))
    class ForbiddenSender:
        def send(self,*args): pytest.fail('no delivery during restore review')
    app=create_app(target/'api.sqlite3',source='device',pico_database=target/'pico.sqlite3',board_id=BOARD,
        device_policy_file=policy,push_sender=ForbiddenSender(),clock=lambda:NOW,interval=3600)
    with TestClient(app):
        assert app.state.push_sender is None
        queue=PushStore(app.state.store)
        assert not PushDelivery(queue,ForbiddenSender(),lambda:NOW).step()
        with app.state.store.connect() as db:
            assert db.execute("SELECT value FROM settings WHERE name='device_push_enabled'").fetchone()==('0',)


def test_guard_blocks_legacy_pair_update_and_enqueue_without_consuming_a_code(rig):
    target,_=restore(rig,save(rig),preserve=True)
    _,api=reopened(rig,target)
    queue=PushStore(api)
    code=queue.create_code('zone-1',NOW)
    with pytest.raises(PushError,match='restore_review_required'):
        queue.pair(code,IID,'b'*22,NOW)
    with pytest.raises(PushError,match='restore_review_required'):
        queue.update(rig.credential,'b'*22,NOW)
    with api.connect() as db:
        before=db.execute('SELECT count(*) FROM push_outbox').fetchone()
        PushStore.enqueue(db,api.events('zone-1',NOW)[0])
        assert db.execute('SELECT count(*) FROM push_outbox').fetchone()==before
        assert db.execute('SELECT count(*) FROM push_codes').fetchone()==(1,)


def test_no_policy_and_empty_pair_roundtrip_is_waiting_not_demo_or_a_new_frame(tmp_path):
    pico=PicoStore(tmp_path/'empty-pico.sqlite3',mode='fixture')
    source=DeviceSource(pico.path,BOARD,'fixture')
    api=TelemetryStore(tmp_path/'empty-api.sqlite3','fixture',BOARD,source.archive.archive_id)
    bundle=tmp_path/'empty-bundle'
    result=create_backup(api.path,pico.path,bundle,source='fixture',board_id=BOARD,clock=lambda:NOW)
    assert result['api_cursor']==result['acquisition_max_id']==0
    assert not (bundle/'device-policy.json').exists()
    restored=tmp_path/'restored'
    report=restore_backup(bundle,restored,source='fixture',board_id=BOARD,clock=lambda:NOW)
    app=create_app(restored/'api.sqlite3',source='fixture',pico_database=restored/'pico.sqlite3',board_id=BOARD,
        allow_fixture_source=True,clock=lambda:NOW,interval=3600)
    with TestClient(app,base_url='https://testserver') as client:
        access=app.state.access_store
        binding=access.pair(access.create_code('zone-1',NOW),IID,NOW)
        result=client.get('/api/v1/zones/zone-1/snapshot',headers={'Authorization':'Bearer '+binding['credential']}).json()
        assert result['origin']=='fixture' and result['connection']=='waiting' and result['history']==[]
        assert all(row['value'] is row['measured_at'] is None for row in result['readings'])
    with pytest.raises(ValueError,match='fresh_caught_up_receiver_required'):
        approve_restore(restored/'api.sqlite3',restored/'pico.sqlite3',source='fixture',board_id=BOARD,
                        restore_id=report['restore_id'],clock=lambda:NOW)


def test_unimported_archive_suffix_is_restored_then_catches_up_once_without_replaying_push(rig):
    # Commit a receiver frame without importing it into the API before the snapshot.
    from agro_pico.protocol import parse_sample
    from agro_pico.transport import Exchange
    template=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
    template['sequence']=25
    sample=parse_sample(json.dumps(template).encode(),template['request_id'],BOARD)
    at=BASE+timedelta(seconds=25)
    rig.pico.save(Exchange(sample,at-timedelta(seconds=1),at,1000))
    bundle=rig.root/'suffix-bundle'
    result=create_backup(rig.api.path,rig.pico.path,bundle,source='device',board_id=BOARD,policy_file=rig.policy_file,clock=lambda:NOW)
    assert result['api_cursor']==5 and result['acquisition_max_id']==6
    target,_=restore(rig,bundle,preserve=True)
    pico,api=reopened(rig,target)
    source=DeviceSource(pico.path,BOARD,'device')
    source.sync(api,NOW)
    before=api.frame(NOW,168)
    assert not source.failed and api.device_cursor()==6 and api.device_received()==NOW
    source.sync(api,NOW)
    assert api.frame(NOW,168)==before
    with api.connect() as db:
        assert not db.execute("SELECT 1 FROM push_outbox WHERE state IN ('pending','inflight')").fetchone()


def test_disk_space_failure_and_backup_timeout_leave_no_published_destination(rig,monkeypatch):
    with monkeypatch.context() as patch:
        patch.setattr(backup.shutil,'disk_usage',lambda path:SimpleNamespace(free=0))
        with pytest.raises(ValueError,match='insufficient_backup_space'): save(rig)
        assert not (rig.root/'bundle').exists()
    original=backup.copy_database
    def expired(source,target,deadline):
        deadline.end=0
        return original(source,target,deadline)
    monkeypatch.setattr(backup,'copy_database',expired)
    with pytest.raises(TimeoutError): save(rig)
    assert not (rig.root/'bundle').exists()


def test_interrupted_restore_never_changes_input_bundle_or_user_paths(rig,monkeypatch):
    bundle=save(rig)
    hashes={path.name:backup.file_info(path,backup.Deadline(10)) for path in bundle.iterdir()}
    original=backup.copy_database
    def interrupted(source,target,deadline):
        if target.name=='pico.sqlite3': raise KeyboardInterrupt()
        return original(source,target,deadline)
    monkeypatch.setattr(backup,'copy_database',interrupted)
    with pytest.raises(KeyboardInterrupt): restore(rig,bundle)
    assert not (rig.root/'restored').exists()
    assert {path.name:backup.file_info(path,backup.Deadline(10)) for path in bundle.iterdir()}==hashes
    assert verify_backup(bundle,source='device',board_id=BOARD)['verified']


def test_approval_cannot_release_review_while_receiver_has_unimported_frames(rig):
    target,report=restore(rig,save(rig),preserve=True)
    pico,api=reopened(rig,target)
    # Separate source/store lets the real fixture writer append without importing into the restored API.
    from agro_pico.protocol import parse_sample
    from agro_pico.transport import Exchange
    template=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
    template['sequence']=25
    sample=parse_sample(json.dumps(template).encode(),template['request_id'],BOARD)
    pico.save(Exchange(sample,NOW-timedelta(seconds=1),NOW,1000))
    with pytest.raises(ValueError,match='fresh_caught_up_receiver_required'):
        approve_restore(api.path,pico.path,source='device',board_id=BOARD,restore_id=report['restore_id'],
                        policy_file=target/'device-policy.json',clock=lambda:NOW)
    assert store_restore_pending(api)


def test_fresh_backup_receipt_alone_is_not_proof_of_a_post_restore_receiver(rig):
    target,report=restore(rig,save(rig),preserve=True)
    pico,api=reopened(rig,target)
    # The snapshot is only five seconds old, but no frame has arrived AFTER the restore.
    with pytest.raises(ValueError,match='fresh_caught_up_receiver_required'):
        approve_restore(api.path,pico.path,source='device',board_id=BOARD,restore_id=report['restore_id'],
                        policy_file=target/'device-policy.json',clock=lambda:NOW)
    assert store_restore_pending(api)


def test_source_databases_are_logically_unchanged_by_backup_and_restore(rig):
    def dumps(path):
        with closing(sqlite3.connect(path)) as db: return list(db.iterdump())
    before=[dumps(rig.api.path),dumps(rig.pico.path)]
    target,_=restore(rig,save(rig),preserve=True)
    assert before==[dumps(rig.api.path),dumps(rig.pico.path)]
    assert not store_restore_pending(rig.api)


def test_restore_cannot_create_a_nested_directory_inside_immutable_backup(rig):
    bundle=save(rig)
    before={path.name for path in bundle.iterdir()}
    with pytest.raises(ValueError,match='restore_destination_inside_backup'):
        restore_backup(bundle,bundle/'nested',source='device',board_id=BOARD,clock=lambda:NOW)
    assert {path.name for path in bundle.iterdir()}==before
    assert verify_backup(bundle,source='device',board_id=BOARD)['verified']


def test_backup_of_a_backup_cannot_write_inside_its_input_bundle(rig):
    bundle=save(rig)
    with pytest.raises(ValueError,match='destination_inside_backup'):
        create_backup(bundle/'api.sqlite3',bundle/'pico.sqlite3',bundle/'nested',source='device',board_id=BOARD,
                      policy_file=bundle/'device-policy.json',clock=lambda:NOW)
    assert not (bundle/'nested').exists()
    assert verify_backup(bundle,source='device',board_id=BOARD)['verified']


@pytest.mark.parametrize('operation',['create','restore'])
def test_sensitive_output_directories_cannot_be_created_inside_a_git_checkout(rig,operation):
    checkout=rig.root/'fake-checkout'
    checkout.mkdir(); (checkout/'.git').mkdir()
    destination=checkout/'private-data'
    with pytest.raises(ValueError,match='destination_inside_git_checkout'):
        if operation=='create':
            create_backup(rig.api.path,rig.pico.path,destination,source='device',board_id=BOARD,
                          policy_file=rig.policy_file,clock=lambda:NOW)
        else:
            restore_backup(save(rig),destination,source='device',board_id=BOARD,clock=lambda:NOW)
    assert not destination.exists()


def test_review_command_cannot_modify_an_immutable_backup_bundle(rig):
    target,report=restore(rig,save(rig),preserve=True)
    pico,api=reopened(rig,target)
    another=rig.root/'quarantined-bundle'
    create_backup(api.path,pico.path,another,source='device',board_id=BOARD,
                  policy_file=target/'device-policy.json',clock=lambda:NOW)
    with pytest.raises(ValueError,match='cannot_approve_backup_bundle'):
        approve_restore(another/'api.sqlite3',another/'pico.sqlite3',source='device',board_id=BOARD,
            restore_id=report['restore_id'],policy_file=another/'device-policy.json',clock=lambda:NOW)
    assert verify_backup(another,source='device',board_id=BOARD)['verified']


@pytest.mark.parametrize('fault',['unknown_trigger','bad_reading','future_clock','nonboolean_access','manifest_duplicate'])
def test_invalid_data_or_metadata_fails_closed(rig,fault):
    if fault=='unknown_trigger':
        with rig.api.connect() as db: db.execute('CREATE TRIGGER unexpected AFTER UPDATE ON settings BEGIN SELECT 1; END')
        with pytest.raises(ValueError): save(rig)
    elif fault=='bad_reading':
        with rig.api.connect() as db:
            payload=db.execute('SELECT payload FROM current_readings LIMIT 1').fetchone()[0]
            data=json.loads(payload); data['value']=True
            db.execute('UPDATE current_readings SET payload=? WHERE sensor_id=?',(json.dumps(data),data['sensor_id']))
        with pytest.raises(ValueError): save(rig)
    else:
        bundle=save(rig)
        if fault=='future_clock':
            with pytest.raises(ValueError,match='restore_clock_before_backup'):
                restore_backup(bundle,rig.root/'must-not-exist',source='device',board_id=BOARD,clock=lambda:BASE)
        elif fault=='nonboolean_access':
            with pytest.raises(ValueError): restore_backup(bundle,rig.root/'must-not-exist',source='device',board_id=BOARD,preserve_access='yes',clock=lambda:NOW)
        else:
            manifest=bundle/'manifest.json'
            manifest.write_text(manifest.read_text().replace('"version": 1','"version": 1, "version": 1'))
            with pytest.raises(ValueError): verify_backup(bundle,source='device',board_id=BOARD)
    assert not (rig.root/'must-not-exist').exists()
