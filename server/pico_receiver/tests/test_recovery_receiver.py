"""Firmware -> simulated CDC -> actual validator/store. Separate fixture DBs only."""
import json
import io
from types import SimpleNamespace
import pytest
from conftest import BOARD, BOOT, Clock, I2C, ADC, DS, Port
from pico_device import Device
from pico_sensors import Sensors
from pico_runtime import UsbLoop
from agro_pico.transport import read_sample
from agro_pico.store import PicoStore
from test_recovery_hardware import SimulatedWatchdogReset


def exchange(clock,port,nonce):
    return read_sample(port,BOARD,monotonic=clock.monotonic,clock=clock.utc,nonce_factory=lambda:nonce)


def test_recovery_frames_keep_nonce_sequence_and_original_host_receipt_in_fixture_archive(tmp_path):
    clock,broken,healthy=Clock(),I2C(),I2C()
    broken.data=b'bad CRC'
    attempts=[]
    sensors=Sensors(broken,ADC(),DS(),clock.sleep_ms,recover_i2c=lambda:attempts.append(True) or healthy,
                    ticks_ms=clock.ticks_ms,ticks_diff=clock.ticks_diff)
    device=Device(BOARD,BOOT,sensors,clock.ticks_ms)
    port=Port(clock,device)
    store=PicoStore(tmp_path/'recovery-fixture.sqlite3',mode='fixture')
    receipts=[]
    for index in range(4):
        nonce=f'{index+1:032x}'
        result=exchange(clock,port,nonce)
        assert store.save(result)
        sample=json.loads(result.sample.payload)
        assert sample['request_id']==nonce and sample['sequence']==index and sample['boot_id']==BOOT
        assert result.received_at==clock.utc() and result.roundtrip_ms<=3000
        air=sample['readings']['air_temperature']
        assert air['status']==('error' if index<3 else 'ok')
        assert air['value']==(None if index<3 else 25.0)
        receipts.append(result.received_at)
        clock.sleep_ms(5000)
    assert attempts==[True] and receipts==sorted(set(receipts))
    latest=store.latest()
    assert latest['received_at']==receipts[-1].isoformat() and latest['source']=='fixture'
    assert PicoStore(store.path,mode='fixture').latest()==latest


def test_simulated_hard_reset_does_not_renew_old_frame_and_new_boot_accepts_sequence_zero(tmp_path):
    clock,ds=Clock(),DS()
    sensors=Sensors(I2C(),ADC(),ds,clock.sleep_ms)
    device=Device(BOARD,BOOT,sensors,clock.ticks_ms)
    port=Port(clock,device)
    store=PicoStore(tmp_path/'watchdog-fixture.sqlite3',mode='fixture')
    first=exchange(clock,port,'1'*32)
    store.save(first)
    before=store.latest()
    def blocked_conversion():
        clock.sleep_ms(8001)
        raise SimulatedWatchdogReset()
    ds.convert_temp=blocked_conversion
    original_write=port.write
    def interrupted_usb_write(command):
        try:
            return original_write(command)
        except SimulatedWatchdogReset:
            raise OSError('fixture Pico reset/disconnected') from None
    port.write=interrupted_usb_write
    with pytest.raises(OSError,match='reset/disconnected'):
        store.save(exchange(clock,port,'2'*32))
    assert store.latest()==before
    rebooted=Device(BOARD,'2'*32,Sensors(I2C(),ADC(),DS(),clock.sleep_ms),lambda:1)
    reconnected=Port(clock,rebooted)
    reconnected.extra=[first.sample.payload.encode()+b'\n']  # Old nonce/boot noise cannot become fresh.
    latest=exchange(clock,reconnected,'3'*32)
    assert PicoStore(store.path,mode='fixture').save(latest)
    assert latest.sample.sequence==0 and latest.sample.boot_id=='2'*32
    assert latest.received_at>first.received_at
    assert store.latest()['sample']['ticks_ms']==1
    assert store.latest()['received_at']==latest.received_at.isoformat()


def test_virtual_idle_minutes_keep_watchdog_fed_without_host_or_measurements():
    clock=Clock()
    class WdtModel:
        def __init__(self): self.last=0; self.feeds=0
        def feed(self):
            assert clock.monotonic()-self.last < 8
            self.last=clock.monotonic(); self.feeds+=1
    class Idle:
        def poll(self,timeout):
            assert timeout==100
            clock.sleep_ms(timeout)
            return []
    def forbidden(*args): pytest.fail('idle must not touch stdin or sensors')
    wdt=WdtModel()
    loop=UsbLoop(SimpleNamespace(reply=forbidden),Idle(),SimpleNamespace(read=forbidden),io.StringIO(),clock.sleep_ms,wdt)
    for _ in range(6000): loop.step()
    assert clock.monotonic()==pytest.approx(600) and wdt.feeds==6000
