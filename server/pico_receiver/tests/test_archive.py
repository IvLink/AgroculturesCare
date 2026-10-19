import json
import sqlite3
from uuid import uuid4
import pytest
from conftest import BOARD,NONCE,BASE
from agro_pico.archive import PicoArchive
from agro_pico.protocol import parse_sample,ProtocolError
from agro_pico.store import PicoStore
from agro_pico.transport import Exchange


def test_readonly_archive_checks_mode_board_and_immutable_archive_identity(tmp_path,payload):
    path=tmp_path/'fixture.sqlite3'
    store=PicoStore(path,mode='fixture')
    sample=parse_sample(json.dumps(payload).encode(),NONCE,BOARD)
    store.save(Exchange(sample,BASE,BASE,0))
    reader=PicoArchive(path,mode='fixture',board_id=BOARD)
    rows=reader.batch(0)
    assert len(rows)==1 and rows[0].exchange.sample==sample
    assert reader.batch(rows[0].cursor)==[]
    with pytest.raises(ProtocolError): PicoArchive(path,mode='hardware',board_id=BOARD)
    with pytest.raises(ProtocolError): PicoArchive(path,mode='fixture',board_id='f'*16)
    with store.connect() as db: db.execute('UPDATE receiver_meta SET archive_id=?',(str(uuid4()),))
    with pytest.raises(ProtocolError): reader.batch(0)


def test_readonly_reader_does_not_create_a_missing_archive(tmp_path):
    with pytest.raises(sqlite3.OperationalError): PicoArchive(tmp_path/'missing.sqlite3',mode='hardware',board_id=BOARD)
    assert list(tmp_path.iterdir())==[]


def test_v1_receiver_upgrade_keeps_frames_and_assigns_stable_archive_identity(tmp_path,payload):
    path=tmp_path/'old.sqlite3'
    store=PicoStore(path,mode='fixture')
    sample=parse_sample(json.dumps(payload).encode(),NONCE,BOARD)
    store.save(Exchange(sample,BASE,BASE,0))
    with store.connect() as db:
        db.execute('ALTER TABLE receiver_meta DROP COLUMN archive_id')
        db.execute('UPDATE receiver_meta SET version=1')
    store=PicoStore(path,mode='fixture')
    first=PicoArchive(path,mode='fixture',board_id=BOARD)
    PicoStore(path,mode='fixture')
    second=PicoArchive(path,mode='fixture',board_id=BOARD)
    assert first.archive_id==second.archive_id
    assert first.batch(0)[0].exchange.sample==sample
