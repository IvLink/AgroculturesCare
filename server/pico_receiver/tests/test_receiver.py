import json
import sqlite3
from dataclasses import replace
from datetime import timedelta, timezone
from pathlib import Path
import pytest
from conftest import BASE, BOARD, NONCE, Port
from agro_pico.__main__ import main
from agro_pico.protocol import ProtocolError, parse_sample
from agro_pico.store import PicoStore
from agro_pico.transport import Exchange, read_sample


def poll(clock, port):
    return read_sample(port,BOARD,monotonic=clock.monotonic,clock=clock.utc,nonce_factory=lambda:NONCE)


def exchange(payload, seconds=1):
    sample=parse_sample(json.dumps(payload).encode(),NONCE,BOARD)
    return Exchange(sample,BASE+timedelta(seconds=seconds),BASE+timedelta(seconds=seconds+1),1000)


def test_host_firmware_to_isolated_sqlite_roundtrip_uses_host_receipt_not_pico_ticks(hardware, tmp_path):
    clock, _, _, _, _, device=hardware
    port=Port(clock,device)
    port.chunks.append(b'old unsolicited data\n')
    result=poll(clock,port)
    store=PicoStore(tmp_path/'pico.sqlite3',mode='fixture')
    assert store.save(result) is True
    last=store.latest()
    assert last['source']=='fixture'
    assert result.received_at==clock.utc()
    assert result.received_at>BASE+timedelta(milliseconds=766)
    assert result.roundtrip_ms==pytest.approx((result.received_at-BASE).total_seconds()*1000,abs=0.001)
    assert last['sample']['ticks_ms']==4000
    assert last['sample']['readings']['soil_moisture']['status']=='uncalibrated'
    assert port.resets==1
    assert json.loads(port.writes[0]) == {'protocol':'agro-pico','version':1,'type':'read','request_id':NONCE}
    assert PicoStore(store.path,mode='fixture').latest()==last


def test_old_nonce_and_boot_noise_do_not_extend_deadline_or_override_the_live_reply(hardware,payload):
    clock, _, _, _, _, device=hardware
    payload['request_id']='b'*32
    port=Port(clock,device)
    port.extra=[json.dumps(payload).encode()+b'\n']
    assert poll(clock,port).sample.sequence==0
    assert clock.seconds<3


@pytest.mark.parametrize('failure',['late','clock_forward','clock_backward','disconnect','wrong_board'])
def test_failed_exchange_does_not_replace_any_saved_value_or_time(hardware,payload,tmp_path,failure):
    clock, _, _, _, _, device=hardware
    store=PicoStore(tmp_path/'pico.sqlite3',mode='fixture')
    store.save(exchange(payload))
    original=store.latest()
    port=Port(clock,device)
    if failure=='late': port.delay=4
    elif failure=='clock_forward':
        original_write=port.write
        def write(request):
            result=original_write(request); clock.jump=30; return result
        port.write=write
    elif failure=='clock_backward':
        original_write=port.write
        def write(request):
            result=original_write(request); clock.jump=-30; return result
        port.write=write
    elif failure=='disconnect': port.disconnected=True
    elif failure=='wrong_board': device.board_id='f'*16
    with pytest.raises((ProtocolError,TimeoutError,OSError)):
        store.save(poll(clock,port))
    assert store.latest()==original


def test_silence_is_timeout_not_zero_values(hardware):
    clock, _, _, _, _, device=hardware
    port=Port(clock,device)
    port.write=lambda request: len(request)
    with pytest.raises(TimeoutError,match='no_fresh_pico_reply'):
        poll(clock,port)
    assert 3<=clock.seconds<3.3


def test_reopen_dedup_out_of_order_and_new_boot_preserve_sequence_contract(payload,tmp_path):
    path=tmp_path/'pico.sqlite3'
    store=PicoStore(path,mode='fixture')
    assert store.save(exchange(payload))
    original=store.latest()
    assert not PicoStore(path,mode='fixture').save(exchange(payload,seconds=2))
    assert store.latest()==original
    payload['sequence']=10
    assert store.save(exchange(payload,seconds=3))
    latest=store.latest()
    payload['sequence']=9
    assert not store.save(exchange(payload,seconds=4))
    assert store.latest()==latest
    payload.update(boot_id='2'*32,sequence=0)
    assert store.save(exchange(payload,seconds=5))
    assert store.latest()['sample']['sequence']==0
    assert store.latest()['sample']['boot_id']=='2'*32


def test_failed_transaction_does_not_advance_dedup_or_publish_half_a_frame(payload,tmp_path):
    store=PicoStore(tmp_path/'pico.sqlite3',mode='fixture')
    assert store.save(exchange(payload))
    original=store.latest()
    with store.connect() as db:
        db.execute("CREATE TRIGGER qa_abort BEFORE INSERT ON sessions BEGIN SELECT RAISE(ABORT,'qa'); END")
    payload['sequence']=1
    with pytest.raises(sqlite3.IntegrityError): store.save(exchange(payload,seconds=2))
    assert store.latest()==original
    with store.connect() as db:
        assert db.execute('SELECT sequence FROM sessions').fetchall()==[(0,)]
        assert db.execute('SELECT count(*) FROM frames').fetchone()==(1,)
        db.execute('DROP TRIGGER qa_abort')
    assert store.save(exchange(payload,seconds=2))


def test_foreign_database_refused_without_changing_any_user_bytes(tmp_path):
    path=tmp_path/'telemetry.sqlite3'
    with sqlite3.connect(path) as db:
        db.execute('CREATE TABLE settings(name TEXT PRIMARY KEY,value TEXT)')
        db.execute("INSERT INTO settings VALUES('site_id','user-existing-site')")
    original=path.read_bytes()
    with pytest.raises(ValueError,match='foreign_database_refused'):
        PicoStore(path,mode='hardware')
    assert path.read_bytes()==original
    assert sorted(p.name for p in tmp_path.iterdir())==['telemetry.sqlite3']


def test_source_modes_cannot_mix_even_after_reopen(payload,tmp_path):
    path=tmp_path/'fixture.sqlite3'
    store=PicoStore(path,mode='fixture')
    store.save(exchange(payload))
    with pytest.raises(ValueError,match='receiver_schema_or_source_mismatch'):
        PicoStore(path,mode='hardware')
    assert store.latest()['source']=='fixture'


def test_fixture_cli_never_opens_serial_or_a_database(capsys,monkeypatch):
    import sys
    import agro_pico.__main__ as cli
    monkeypatch.setattr(cli,'PicoStore',lambda *a,**k: pytest.fail('fixture must not open SQLite'))
    monkeypatch.setitem(sys.modules,'serial',None)
    path=Path(__file__).resolve().parents[1]/'fixtures'/'uncalibrated-v1.jsonl'
    assert main(['--check-fixture',str(path),'--board-id',BOARD])==0
    assert json.loads(capsys.readouterr().out)=={'source':'fixture','validated':1,'database_writes':0,'freshness_verified':False}


def test_fixture_cli_cannot_be_redirected_into_a_real_database(tmp_path):
    path=tmp_path/'must-not-exist.sqlite3'
    with pytest.raises(SystemExit) as error:
        main(['--board-id',BOARD,'--check-fixture','unused','--db',str(path)])
    assert error.value.code==2
    assert not path.exists()


def test_invalid_exchange_time_cannot_change_storage(payload,tmp_path):
    store=PicoStore(tmp_path/'fixture.sqlite3',mode='fixture')
    valid=exchange(payload)
    for bad in (replace(valid,roundtrip_ms=-1), replace(valid,roundtrip_ms=3001),
                replace(valid,received_at=BASE+timedelta(days=1)),
                replace(valid,received_at=valid.received_at.astimezone(timezone(timedelta(hours=3)))),
                replace(valid,received_at=BASE.replace(tzinfo=None))):
        with pytest.raises(ValueError): store.save(bad)
    assert store.latest() is None


def test_hardware_cli_once_uses_bounded_serial_and_does_not_invent_data(hardware,tmp_path,monkeypatch,capsys):
    import sys
    from types import SimpleNamespace
    import agro_pico.__main__ as cli
    clock, _, _, _, _, device=hardware
    port=Port(clock,device)
    closed=[]
    class Serial:
        def __init__(self,name,baud,**options):
            assert name=='COM-fixture-only' and baud==115200
            assert options['timeout']==0.2 and options['write_timeout']==2
        def __enter__(self): return port
        def __exit__(self,*args): closed.append(True)
    monkeypatch.setitem(sys.modules,'serial',SimpleNamespace(Serial=Serial,SerialException=OSError))
    monkeypatch.setattr(cli,'read_sample',lambda p,b:poll(clock,p))
    path=tmp_path/'hardware-cli-fixture.sqlite3'
    assert main(['--port','COM-fixture-only','--board-id',BOARD,'--db',str(path),'--once'])==0
    result=json.loads(capsys.readouterr().out)
    assert result=={'source':'hardware','accepted':True,'board_id':BOARD,'sequence':0,'received_at':clock.utc().isoformat()}
    assert closed==[True]
    assert PicoStore(path,mode='hardware').latest()['sample']['sequence']==0


def test_cli_disconnect_once_keeps_an_empty_store_and_returns_failure(tmp_path,monkeypatch):
    import sys
    from types import SimpleNamespace
    def failed(*args,**kwargs): raise OSError('fixture disconnected')
    monkeypatch.setitem(sys.modules,'serial',SimpleNamespace(Serial=failed,SerialException=OSError))
    path=tmp_path/'disconnect.sqlite3'
    assert main(['--port','COM-fixture-only','--board-id',BOARD,'--db',str(path),'--once'])==1
    assert PicoStore(path,mode='hardware').latest() is None


def test_seven_day_pruning_does_not_forget_old_sequence_high_water(payload,tmp_path):
    store=PicoStore(tmp_path/'pico.sqlite3',mode='fixture')
    first=exchange(payload)
    assert store.save(first)
    payload['sequence']=1
    assert store.save(exchange(payload,seconds=8*86400))
    with store.connect() as db:
        assert db.execute('SELECT sequence FROM frames').fetchall()==[(1,)]
    last=store.latest()
    assert not store.save(replace(first,requested_at=BASE+timedelta(days=9),received_at=BASE+timedelta(days=9,seconds=1)))
    assert store.latest()==last


def test_concurrent_duplicate_transactions_commit_only_one_frame(payload,tmp_path):
    from concurrent.futures import ThreadPoolExecutor
    store=PicoStore(tmp_path/'pico.sqlite3',mode='fixture')
    frame=exchange(payload)
    with ThreadPoolExecutor(max_workers=2) as executor:
        results=list(executor.map(store.save,[frame,frame]))
    assert sorted(results)==[False,True]
    with store.connect() as db:
        assert db.execute('SELECT count(*) FROM frames').fetchone()==(1,)
        assert db.execute('SELECT sequence FROM sessions').fetchall()==[(0,)]


def test_default_challenge_changes_each_poll_and_late_previous_reply_is_ignored(hardware,monkeypatch):
    import agro_pico.transport as transport
    clock, _, _, _, _, device=hardware
    port=Port(clock,device)
    nonces=iter([NONCE,'b'*32])
    def token_hex(count):
        assert count==16
        return next(nonces)
    monkeypatch.setattr(transport.secrets,'token_hex',token_hex)
    first=read_sample(port,BOARD,monotonic=clock.monotonic,clock=clock.utc)
    port.extra=[first.sample.payload.encode()+b'\n']
    second=read_sample(port,BOARD,monotonic=clock.monotonic,clock=clock.utc)
    assert second.sample.sequence==1
    assert [json.loads(body)['request_id'] for body in port.writes]==[NONCE,'b'*32]


def test_partial_command_write_is_an_io_error_not_a_successful_sample(hardware):
    clock, _, _, _, _, device=hardware
    port=Port(clock,device)
    port.write=lambda request:len(request)-1
    port.read=lambda size:pytest.fail('must not wait for a reply to an incomplete command')
    with pytest.raises(OSError,match='incomplete_serial_write'):
        poll(clock,port)
