"""All databases/credentials/FIDs below are isolated software fixtures. No live backup/FCM."""
import json
import os
import sqlite3
from contextlib import closing
from datetime import timedelta
from pathlib import Path
from types import SimpleNamespace
import pytest
from agro_pico.store import PicoStore
from agro_site.backup import create_backup, verify_backup, restore_backup, approve_restore, main
from agro_site import backup
from agro_site.device_policy import DevicePolicy
from agro_site.device_source import DeviceSource
from agro_site.store import TelemetryStore
from agro_site.access_store import SiteAccessStore, AccessError
from agro_site.push_store import PushStore, PushError
from agro_site.restore_guard import store_restore_pending
from test_device_events import policy_data, frame, BASE, BOARD

IID='7924971e-15f1-47d5-9f75-41211e684e39'
NOW=BASE+timedelta(seconds=25)


@pytest.fixture
def rig(tmp_path):
    pico=PicoStore(tmp_path/'test-acquisition.sqlite3',mode='hardware')
    source=DeviceSource(pico.path,BOARD,'device')
    policy=DevicePolicy.model_validate(policy_data())
    policy_file=tmp_path/'test-policy.json'
    policy_file.write_text(policy.model_dump_json())
    api=TelemetryStore(tmp_path/'test-api.sqlite3','device',BOARD,source.archive.archive_id,policy=policy)
    access=SiteAccessStore(api)
    binding=access.pair(access.create_code('zone-1',BASE),IID,BASE)
    PushStore(api).register_access(IID,'zone-1',binding['credential'],'a'*22,BASE)
    for second in (0,5,10,15,20): frame((pico,source,api,policy),second)
    return SimpleNamespace(pico=pico,source=source,api=api,policy=policy,policy_file=policy_file,
                           credential=binding['credential'],root=tmp_path)


def save(rig, name='bundle'):
    path=rig.root/name
    result=create_backup(rig.api.path,rig.pico.path,path,source='device',board_id=BOARD,
                         policy_file=rig.policy_file,clock=lambda:NOW)
    assert result['verified'] and result['api_cursor']==5 and result['acquisition_max_id']==5
    return path


def restore(rig,bundle,*,preserve=False,name='restored'):
    target=rig.root/name
    result=restore_backup(bundle,target,source='device',board_id=BOARD,preserve_access=preserve,clock=lambda:NOW)
    return target,result


def reopened(rig,target):
    pico=PicoStore(target/'pico.sqlite3',mode='hardware')
    api=TelemetryStore(target/'api.sqlite3','device',BOARD,rig.source.archive.archive_id,policy=rig.policy)
    return pico,api


def test_pair_roundtrip_preserves_readings_times_history_events_ledger_and_explicit_access(rig):
    before_frame=rig.api.frame(NOW,168)
    before_events=rig.api.events('zone-1',NOW)
    before_latest=rig.pico.latest()
    bundle=save(rig)
    assert verify_backup(bundle,source='device',board_id=BOARD)['verified']
    target,report=restore(rig,bundle,preserve=True)
    pico,api=reopened(rig,target)
    assert report['access_preserved'] and report['push_review_required']
    assert api.frame(NOW,168)==before_frame and api.events('zone-1',NOW)==before_events
    assert pico.latest()==before_latest and api.device_cursor()==5 and api.device_received()==BASE+timedelta(seconds=20)
    assert SiteAccessStore(api).authorize(rig.credential)=={'installation_id':IID,'zone_id':'zone-1'}
    assert store_restore_pending(api)
    assert DevicePolicy.model_validate_json((target/'device-policy.json').read_text()).push_enabled is False
    # A duplicate original frame cannot advance a restored archive's durable sequence ledger.
    previous=rig.source.archive.batch(4)[0].exchange
    assert not pico.save(previous) and pico.latest()==before_latest
    with api.connect() as db:
        assert db.execute('SELECT enabled,fid FROM push_devices').fetchall()==[(0,None)]
        assert db.execute('SELECT state,lease_id FROM push_outbox').fetchall()==[('cancelled',None)]


def test_default_restore_revokes_old_access_and_drops_unused_codes_not_history(rig):
    access=SiteAccessStore(rig.api)
    access.create_code('zone-1',NOW)
    PushStore(rig.api).create_code('zone-1',NOW)
    bundle=save(rig)
    target,report=restore(rig,bundle)
    _,api=reopened(rig,target)
    assert not report['access_preserved']
    with pytest.raises(AccessError): SiteAccessStore(api).authorize(rig.credential)
    with api.connect() as db:
        assert db.execute('SELECT count(*) FROM site_access_codes').fetchone()==(0,)
        assert db.execute('SELECT count(*) FROM push_codes').fetchone()==(0,)
    assert api.frame(NOW,168)==rig.api.frame(NOW,168)
    fresh=SiteAccessStore(api)
    repaired=fresh.pair(fresh.create_code('zone-1',NOW),IID,NOW)
    assert fresh.authorize(repaired['credential'])['installation_id']==IID
    with pytest.raises(PushError,match='restore_review_required'):
        PushStore(api).register_access(IID,'zone-1',repaired['credential'],'b'*22,NOW)


def test_restore_cancels_inflight_lease_and_cannot_send_or_register_until_review(rig):
    item=PushStore(rig.api).claim(BASE+timedelta(seconds=20))
    assert item is not None
    target,_=restore(rig,save(rig),preserve=True)
    _,api=reopened(rig,target)
    queue=PushStore(api)
    assert queue.claim(NOW) is None
    queue.acknowledge(item)
    queue.fail(item,NOW)
    with pytest.raises(PushError,match='restore_review_required'):
        queue.register_access(IID,'zone-1',rig.credential,'b'*22,NOW)
    with api.connect() as db:
        assert db.execute('SELECT state,lease_id FROM push_outbox').fetchall()==[('cancelled',None)]
    assert PushStore(rig.api).store is rig.api  # The original lease/database was not rewritten.
    with rig.api.connect() as db:
        assert db.execute('SELECT state FROM push_outbox').fetchone()==('inflight',)


def test_revoked_in_snapshot_stays_revoked_even_with_explicit_preserve(rig):
    SiteAccessStore(rig.api).revoke(IID)
    target,_=restore(rig,save(rig),preserve=True)
    _,api=reopened(rig,target)
    with pytest.raises(AccessError): SiteAccessStore(api).authorize(rig.credential)


@pytest.mark.parametrize('kind',['backup','restore'])
def test_existing_destination_is_never_overwritten_or_cleaned(rig,kind):
    destination=rig.root/'user-files'
    destination.mkdir()
    user=destination/'notes.txt'; user.write_text('owner work')
    if kind=='backup':
        with pytest.raises(FileExistsError): create_backup(rig.api.path,rig.pico.path,destination,
            source='device',board_id=BOARD,policy_file=rig.policy_file,clock=lambda:NOW)
    else:
        bundle=save(rig)
        with pytest.raises(FileExistsError): restore_backup(bundle,destination,source='device',board_id=BOARD,clock=lambda:NOW)
    assert user.read_text()=='owner work' and {p.name for p in destination.iterdir()}=={'notes.txt'}


def test_failed_second_copy_removes_only_new_partial_directory(rig,monkeypatch):
    original=backup.copy_database
    calls=[]
    def interrupted(source,target,deadline):
        calls.append(target.name)
        if target.name=='pico.sqlite3': raise OSError('test-only disk failure')
        return original(source,target,deadline)
    monkeypatch.setattr(backup,'copy_database',interrupted)
    with pytest.raises(OSError): save(rig)
    assert calls==['api.sqlite3','pico.sqlite3'] and not (rig.root/'bundle').exists()
    assert rig.api.device_cursor()==5 and rig.pico.latest()['sample']['sequence']==20


@pytest.mark.parametrize('fault',['digest','manifest_identity','wrong_board','wrong_source','extra_file','missing_file','invalid_version','traversal'])
def test_corrupt_or_mixed_bundle_is_rejected_before_restore_destination_exists(rig,fault):
    bundle=save(rig)
    manifest=json.loads((bundle/'manifest.json').read_text())
    source,board='device',BOARD
    if fault=='digest':
        with (bundle/'api.sqlite3').open('ab') as output: output.write(b'corruption')
    elif fault=='manifest_identity': manifest['info']['archive_id']='00000000-0000-0000-0000-000000000000'
    elif fault=='wrong_board': board='f'*16
    elif fault=='wrong_source': source='fixture'
    elif fault=='extra_file': (bundle/'unexpected.pem').write_text('not a real key')
    elif fault=='missing_file': (bundle/'pico.sqlite3').unlink()
    elif fault=='invalid_version': manifest['version']=True
    else: manifest['files']['../escape.sqlite3']=manifest['files'].pop('pico.sqlite3')
    if fault in ('manifest_identity','invalid_version','traversal'):
        (bundle/'manifest.json').write_text(json.dumps(manifest))
    target=rig.root/'must-not-exist'
    with pytest.raises((ValueError,OSError,sqlite3.Error)):
        restore_backup(bundle,target,source=source,board_id=board,clock=lambda:NOW)
    assert not target.exists()


@pytest.mark.parametrize('fault',['cursor_ahead','cursor_pruned','ledger_behind','ledger_ahead','current_time','wrong_policy','foreign_database','same_database'])
def test_inconsistent_source_pair_never_publishes_a_backup(rig,fault):
    policy=rig.policy_file; pico=rig.pico.path
    if fault=='cursor_ahead':
        with rig.api.connect() as db: db.execute("UPDATE settings SET value='6' WHERE name='pico_cursor'")
    elif fault=='cursor_pruned':
        with rig.pico.connect() as db: db.execute('DELETE FROM frames WHERE id=5')
    elif fault=='ledger_behind':
        with rig.pico.connect() as db: db.execute('UPDATE sessions SET sequence=19')
    elif fault=='ledger_ahead':
        with rig.pico.connect() as db: db.execute('UPDATE sessions SET sequence=21')
    elif fault=='current_time':
        with rig.api.connect() as db: db.execute("UPDATE settings SET value=? WHERE name='pico_received'",(BASE.isoformat(),))
    elif fault=='wrong_policy':
        data=policy_data(); data['rules'][0]['threshold']=34
        policy.write_text(json.dumps(data))
    elif fault=='foreign_database':
        pico=rig.root/'foreign.sqlite3'
        with sqlite3.connect(pico) as db: db.execute('CREATE TABLE owner_notes(value)')
    else: pico=rig.api.path
    with pytest.raises((ValueError,sqlite3.Error)):
        create_backup(rig.api.path,pico,rig.root/'bundle',source='device',board_id=BOARD,policy_file=policy,clock=lambda:NOW)
    assert not (rig.root/'bundle').exists()


def test_wal_pages_are_included_not_just_the_main_database_files(rig):
    with closing(sqlite3.connect(rig.api.path)) as api_reader, closing(sqlite3.connect(rig.pico.path)) as pico_reader:
        for db in (api_reader,pico_reader):
            db.execute('BEGIN'); db.execute('SELECT name FROM sqlite_master').fetchall()
        frame((rig.pico,rig.source,rig.api,rig.policy),25)
        assert Path(str(rig.api.path)+'-wal').stat().st_size>0
        assert Path(str(rig.pico.path)+'-wal').stat().st_size>0
        bundle=rig.root/'wal-bundle'
        result=create_backup(rig.api.path,rig.pico.path,bundle,source='device',board_id=BOARD,
            policy_file=rig.policy_file,clock=lambda:BASE+timedelta(seconds=30))
        assert result['api_cursor']==6 and result['acquisition_max_id']==6
        assert not list(bundle.glob('*-wal')) and not list(bundle.glob('*-shm'))
        assert verify_backup(bundle,source='device',board_id=BOARD)['api_cursor']==6


def test_online_writers_do_not_change_the_pinned_pair_or_force_a_new_sample(rig,monkeypatch):
    before=rig.api.frame(NOW,168)
    original=backup.copy_database
    changed=[]
    def live_write(source,target,deadline):
        if not changed:
            changed.append(True)
            frame((rig.pico,rig.source,rig.api,rig.policy),25)
        return original(source,target,deadline)
    monkeypatch.setattr(backup,'copy_database',live_write)
    bundle=save(rig)
    target,report=restore(rig,bundle,preserve=True)
    _,api=reopened(rig,target)
    assert api.frame(NOW,168)==before and api.device_cursor()==5
    assert rig.api.device_cursor()==6


def test_review_requires_matching_restore_id_caught_up_cursor_and_fresh_real_receipt(rig):
    target,report=restore(rig,save(rig),preserve=True)
    pico,api=reopened(rig,target)
    args=dict(source='device',board_id=BOARD,restore_id=report['restore_id'],policy_file=target/'device-policy.json')
    with pytest.raises(ValueError): approve_restore(api.path,pico.path,**args,clock=lambda:BASE+timedelta(seconds=60))
    frame((pico,DeviceSource(pico.path,BOARD,'device'),api,rig.policy),60)
    wrong={**args,'restore_id':'00000000-0000-0000-0000-000000000000'}
    with pytest.raises(ValueError): approve_restore(api.path,pico.path,**wrong,clock=lambda:BASE+timedelta(seconds=60))
    assert store_restore_pending(api)
    result=approve_restore(api.path,pico.path,**args,clock=lambda:BASE+timedelta(seconds=60))
    assert result['restart_api_required'] and not result['push_review_required']
    assert not store_restore_pending(api)
    # Review does not revive old subscriptions or cancelled deliveries.
    assert PushStore(api).claim(BASE+timedelta(seconds=60)) is None
    with api.connect() as db: assert db.execute('SELECT enabled,fid FROM push_devices').fetchall()==[(0,None)]
    PushStore(api).register_access(IID,'zone-1',rig.credential,'b'*22,BASE+timedelta(seconds=60))


def test_cli_error_does_not_echo_credentials_or_payloads(rig,capsys):
    bundle=save(rig)
    (bundle/'manifest.json').write_text(rig.credential)
    result=main(['verify','--bundle',str(bundle),'--source','device','--board-id',BOARD])
    captured=capsys.readouterr()
    assert result==1 and rig.credential not in captured.out+captured.err
    assert json.loads(captured.out)['error']=='backup_operation_failed'


def test_cli_create_verify_restore_cycle_uses_only_explicit_new_paths(rig,capsys):
    bundle=rig.root/'cli-bundle'
    base=['--source','device','--board-id',BOARD]
    assert main(['create','--api-db',str(rig.api.path),'--pico-db',str(rig.pico.path),
        '--policy',str(rig.policy_file),'--destination',str(bundle),*base])==0
    created=json.loads(capsys.readouterr().out)
    assert created['ok'] and created['verified']
    assert main(['verify','--bundle',str(bundle),*base])==0
    assert json.loads(capsys.readouterr().out)['bundle_id']==created['bundle_id']
    target=rig.root/'cli-restored'
    assert main(['restore','--bundle',str(bundle),'--destination',str(target),*base])==0
    restored=json.loads(capsys.readouterr().out)
    assert restored['push_review_required'] and not restored['access_preserved']
    assert rig.credential not in json.dumps(created)+json.dumps(restored)


def test_pruned_frames_do_not_erase_historical_boot_sequence_ledger_on_restore(rig):
    from agro_pico.protocol import parse_sample
    from agro_pico.transport import Exchange
    from test_device_source import ROOT
    old=rig.source.archive.batch(4)[0].exchange
    template=json.loads((ROOT/'server/pico_receiver/fixtures/uncalibrated-v1.jsonl').read_text())
    template.update(boot_id='2'*32,sequence=0)
    at=BASE+timedelta(days=8)
    sample=parse_sample(json.dumps(template).encode(),template['request_id'],BOARD)
    rig.pico.save(Exchange(sample,at-timedelta(seconds=1),at,1000))
    rig.source.sync(rig.api,at)
    assert not rig.source.failed and rig.api.device_cursor()==6
    with rig.pico.connect() as db:
        assert db.execute('SELECT count(*) FROM frames').fetchone()==(1,)
        assert db.execute('SELECT count(*) FROM sessions').fetchone()==(2,)
    bundle=rig.root/'pruned-bundle'
    create_backup(rig.api.path,rig.pico.path,bundle,source='device',board_id=BOARD,
                  policy_file=rig.policy_file,clock=lambda:at)
    target=rig.root/'pruned-restored'
    restore_backup(bundle,target,source='device',board_id=BOARD,clock=lambda:at)
    restored=PicoStore(target/'pico.sqlite3',mode='hardware')
    from dataclasses import replace
    replay=replace(old,requested_at=at,received_at=at+timedelta(seconds=1))
    assert not restored.save(replay)
    assert restored.latest()['sample']['boot_id']=='2'*32


@pytest.mark.skipif(os.name=='nt',reason='POSIX permission bits only; Windows requires an appropriate parent ACL')
def test_bundle_permissions_are_private_on_posix(rig):
    bundle=save(rig)
    assert bundle.stat().st_mode & 0o777 == 0o700
    assert all(file.stat().st_mode & 0o777 == 0o600 for file in bundle.iterdir())
