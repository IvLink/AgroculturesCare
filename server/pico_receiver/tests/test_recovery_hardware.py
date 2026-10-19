"""GPIO/watchdog models are test doubles, not evidence of electrical recovery on a Pico."""
import importlib.util
import io
import json
import sys
from types import SimpleNamespace
import pytest
from conftest import BOARD, BOOT, NONCE, ROOT, Clock, I2C, ADC, DS
from pico_hardware import Hardware, maintenance_requested
from pico_recovery import clear_i2c
from pico_runtime import UsbLoop
from pico_sensors import Sensors
from agro_pico.protocol import parse_sample
from test_firmware import request
from test_recovery import configuration, Poll, Watchdog


class Pins:
    def __init__(self, release_after=0, scl_stuck=False, fail_scl_init=False):
        self.pins, self.calls, self.rises = {}, [], 0
        self.release_after, self.scl_stuck, self.fail_scl_init = release_after, scl_stuck, fail_scl_init
        owner=self

        class Pin:
            IN, OPEN_DRAIN, PULL_UP = 0, 2, 1

            def __new__(cls, number, *args, **kwargs):
                if number==1 and owner.fail_scl_init:
                    raise OSError('fixture GPIO setup failure')
                if number not in owner.pins:
                    owner.pins[number]=super().__new__(cls)
                    owner.pins[number].number=number
                    owner.pins[number].mode=None
                    owner.pins[number].drive=1
                return owner.pins[number]

            def __init__(self, number, mode=None, pull=None, *, value=None):
                if mode is not None:
                    self.init(mode,pull,value=value)

            def init(self, mode, pull=None, *, value=None):
                assert mode in (self.IN,self.OPEN_DRAIN), 'No push-pull output is allowed'
                owner.calls.append(('init',self.number,mode,pull,value))
                self.mode=mode
                if mode==self.IN:
                    self.drive=1
                elif value is not None:
                    self.value(value)

            def value(self, value=None):
                if value is not None:
                    assert self.mode==self.OPEN_DRAIN
                    owner.calls.append(('value',self.number,value))
                    if self.number==1 and self.drive==0 and value==1:
                        owner.rises+=1
                    self.drive=value
                    return
                if self.mode!=self.IN and self.drive==0:
                    return 0
                if self.number==1 and owner.scl_stuck:
                    return 0
                if self.number==0 and owner.rises < owner.release_after:
                    return 0
                return 1

        self.Pin=Pin


@pytest.mark.parametrize('release_after',[0,1,3,9])
def test_bus_clear_releases_sda_with_at_most_nine_clocks_then_stop(release_after):
    pins,clock=Pins(release_after),Clock()
    clear_i2c(pins,clock.sleep_us)
    assert pins.rises==release_after+1  # Plus the STOP's SCL release.
    assert set(pins.pins)=={0,1}
    assert all(pin.mode==pins.Pin.IN and pin.drive==1 for pin in pins.pins.values())
    assert clock.seconds < 0.001


def test_sda_permanently_low_fails_bounded_and_releases_both_outputs():
    pins,clock=Pins(release_after=999),Clock()
    with pytest.raises(OSError,match='bus_not_released'): clear_i2c(pins,clock.sleep_us)
    assert pins.rises==10
    assert all(pin.mode==pins.Pin.IN for pin in pins.pins.values())
    assert clock.seconds < 0.001


def test_scl_permanently_low_never_clocks_forever_or_drives_a_high_level():
    pins,clock=Pins(scl_stuck=True),Clock()
    with pytest.raises(OSError,match='scl_held_low'): clear_i2c(pins,clock.sleep_us)
    assert pins.rises==0
    assert clock.seconds==pytest.approx(0.001)
    assert all(pin.mode==pins.Pin.IN and pin.drive==1 for pin in pins.pins.values())


def test_partial_gpio_setup_failure_still_releases_sda():
    pins=Pins(fail_scl_init=True)
    with pytest.raises(OSError): clear_i2c(pins,lambda us:None)
    assert pins.pins[0].mode==pins.Pin.IN


def test_boot_jumper_requires_low_after_pullup_settling_not_a_single_transient():
    clock=Clock()
    readings=iter([0,1])
    def pin(number,mode,pull):
        assert (number,mode,pull)==(15,0,1)
        return SimpleNamespace(value=lambda:next(readings))
    pin.IN,pin.PULL_UP=0,1
    assert not maintenance_requested(SimpleNamespace(Pin=pin),clock.sleep_ms)
    assert clock.seconds==pytest.approx(0.020)


def test_sht_recovery_reconfigures_i2c_timeout_and_soft_resets_before_fresh_conversion():
    pins,clock,bus=Pins(release_after=3),Clock(),I2C()
    calls=[]
    def make_i2c(number,**options):
        calls.append((number,options)); return bus
    machine=SimpleNamespace(Pin=pins.Pin,I2C=make_i2c)
    hardware=Hardware(machine,None,None,clock,0x45,50000)
    assert hardware.recover_i2c() is bus
    assert calls==[(0,dict(sda=pins.pins[0],scl=pins.pins[1],freq=100000,timeout=50000))]
    assert bus.calls==[('write',0x45,b'\x30\xa2')]
    assert clock.seconds >= 0.015
    values=Sensors(bus,ADC(),DS(),clock.sleep_ms,address=0x45).sample()
    assert values['air_temperature']['value']==25.0
    assert bus.calls[1:]==[('write',0x45,b'\x24\x00'),('read',0x45,6)]


def test_sht_reset_nack_is_failure_not_a_recovered_bus():
    pins,clock=Pins(),Clock()
    class Offline:
        def writeto(self,*args): raise OSError('fixture absent SHT')
    def peripheral(*args,**kwargs):
        for pin in pins.pins.values(): pin.mode, pin.drive = 99, 0  # Simulated alternate-function ownership.
        return Offline()
    hardware=Hardware(SimpleNamespace(Pin=pins.Pin,I2C=peripheral),None,None,clock,0x44,50000)
    with pytest.raises(OSError,match='absent SHT'): hardware.recover_i2c()
    assert all(pin.mode==pins.Pin.IN and pin.drive==1 for pin in pins.pins.values())


@pytest.mark.parametrize('stage',['reset','bus_clear'])
def test_gpio_cleanup_error_cannot_hide_fatal_reset_failure(monkeypatch,stage):
    pins,clock=Pins(release_after=3),Clock()
    state={'cleanup':False}; attempted=[]
    original=pins.Pin.init
    def init(pin,mode,*args,**kwargs):
        if state['cleanup'] and mode==pins.Pin.IN:
            attempted.append(pin.number)
            raise OSError('fixture cleanup failure')
        return original(pin,mode,*args,**kwargs)
    monkeypatch.setattr(pins.Pin,'init',init)
    class FatalBus:
        def writeto(self,*args):
            state['cleanup']=True
            raise MemoryError('fixture original fatal')
    if stage=='bus_clear':
        def failed_sleep(*args):
            state['cleanup']=True
            raise MemoryError('fixture original fatal')
        clock.sleep_us=failed_sleep
    hardware=Hardware(SimpleNamespace(Pin=pins.Pin,I2C=lambda *a,**k:FatalBus()),None,None,clock,0x44,50000)
    with pytest.raises(MemoryError,match='original fatal'): hardware.recover_i2c()
    assert attempted==[0,1]


@pytest.mark.parametrize('present',[True,False])
def test_onewire_recovery_releases_gp2_and_requires_presence_before_new_driver(present):
    pins,clock=Pins(),Clock()
    calls=[]
    class OneWireError(Exception): pass
    class Wire:
        def __init__(self,pin): calls.append(('wire',pin.number))
        def reset(self,required):
            calls.append(('reset',required))
            if not present: raise OneWireError()
    new_ds=DS()
    def driver(wire): calls.append(('driver',)); return new_ds
    hardware=Hardware(SimpleNamespace(Pin=pins.Pin),SimpleNamespace(OneWire=Wire),SimpleNamespace(DS18X20=driver),clock,0x44,50000)
    if present:
        assert hardware.recover_ds18b20() is new_ds
        assert calls==[('wire',2),('reset',True),('driver',)]
    else:
        with pytest.raises(OneWireError): hardware.recover_ds18b20()
        assert calls==[('wire',2),('reset',True)]
    assert set(pins.pins)=={2} and pins.pins[2].mode==pins.Pin.OPEN_DRAIN and pins.pins[2].drive==1
    assert clock.seconds==pytest.approx(0.001)


def test_adc_recovery_reconstructs_only_gp26_without_touching_sensor_power():
    pins,adc=Pins(),ADC()
    calls=[]
    hardware=Hardware(SimpleNamespace(Pin=pins.Pin,ADC=lambda pin:calls.append(pin.number) or adc),None,None,Clock(),0x44,50000)
    assert hardware.adc() is adc and calls==[26] and set(pins.pins)=={26}


@pytest.fixture
def main_module(monkeypatch,hardware):
    clock,i2c,adc,ds,_,_=hardware
    calls=[]; wdt=Watchdog()
    def make_wdt(*,timeout): calls.append(('wdt',timeout)); return wdt
    def make_i2c(*args,**kwargs): calls.append(('i2c',)); return i2c
    def pin_factory(number,*args):
        if number==15:
            assert args==(0,1)
            return SimpleNamespace(value=lambda:1)
        return number
    pin_factory.IN,pin_factory.PULL_UP=0,1
    machine=SimpleNamespace(Pin=pin_factory,I2C=make_i2c,ADC=lambda pin:adc,WDT=make_wdt,
                            unique_id=lambda:bytes.fromhex(BOARD))
    monkeypatch.setitem(sys.modules,'machine',machine)
    monkeypatch.setitem(sys.modules,'onewire',SimpleNamespace(OneWire=lambda pin:object(),OneWireError=OSError))
    monkeypatch.setitem(sys.modules,'ds18x20',SimpleNamespace(DS18X20=lambda wire:ds))
    spec=importlib.util.spec_from_file_location('pico_recovery_main_fixture',ROOT/'firmware/pico_h/main.py')
    module=importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
    stdin,stdout=io.StringIO(request()+'\n'),io.StringIO()
    class MainPoll(Poll):
        def register(self,stream,events): assert stream is stdin and events==1
        def poll(self,timeout):
            if stdin.tell()==len(stdin.getvalue()): raise KeyboardInterrupt()
            return super().poll(timeout)
    module.sys=SimpleNamespace(stdin=stdin,stdout=stdout)
    module.select=SimpleNamespace(poll=MainPoll,POLLIN=1)
    module.time=clock
    module.os=SimpleNamespace(urandom=lambda count:bytes.fromhex(BOOT))
    module.config=configuration()
    return module,calls,wdt,stdout


def test_main_validates_before_watchdog_or_sensor_hardware_initialization(main_module):
    module,calls,wdt,stdout=main_module
    module.config.SOIL_DRY_RAW=50000
    with pytest.raises(ValueError,match='soil_calibration'): module.run()
    assert calls==[] and wdt.feeds==0 and stdout.getvalue()==''


@pytest.mark.parametrize('acknowledged',[0,1,None])
def test_sht_reset_requires_both_command_bytes_to_be_acknowledged(acknowledged):
    pins,clock=Pins(),Clock()
    bus=SimpleNamespace(writeto=lambda *args:acknowledged)
    hardware=Hardware(SimpleNamespace(Pin=pins.Pin,I2C=lambda *a,**k:bus),None,None,clock,0x44,50000)
    with pytest.raises(OSError,match='reset_not_acknowledged'): hardware.recover_i2c()


def test_cold_boot_service_jumper_bypasses_even_invalid_config_without_arming_wdt(main_module):
    module,calls,wdt,stdout=main_module
    def held_low(number,*args):
        assert number==15 and args==(0,1)
        return SimpleNamespace(value=lambda:0)
    held_low.IN,held_low.PULL_UP=0,1
    module.machine.Pin=held_low
    module.config.WATCHDOG_TIMEOUT_MS=-1
    module.run()
    assert calls==[] and wdt.feeds==0 and stdout.getvalue()==''


def test_maintenance_mode_disables_wdt_explicitly_but_still_produces_valid_new_frames(main_module):
    module,calls,wdt,stdout=main_module
    module.config.WATCHDOG_ENABLED=False
    with pytest.raises(KeyboardInterrupt): module.run()
    assert calls==[('i2c',)] and wdt.feeds==0
    data=json.loads(parse_sample(stdout.getvalue().encode(),NONCE,BOARD).payload)
    assert data['firmware']=='0.2.0' and data['sequence']==0


def test_unknown_initialization_failure_occurs_after_wdt_is_armed_and_never_feeds_it(main_module):
    module,calls,wdt,_=main_module
    def failed(*args,**kwargs): raise MemoryError('fixture initialization failure')
    module.machine.I2C=failed
    with pytest.raises(MemoryError): module.run()
    assert calls==[('wdt',8000)] and wdt.feeds==0


class SimulatedWatchdogReset(BaseException):
    pass


@pytest.mark.parametrize('stage',['poll','read','sample','write'])
def test_simulated_blocked_stage_can_expire_watchdog_without_intermediate_feed(stage):
    now=[0]; feeds=[]
    # This explicitly emulates a hardware timer. It does NOT run an actual WDT on CPython.
    class ModelWdt:
        def feed(self): feeds.append(now[0])
    def blocked(*args):
        now[0]+=8001
        if now[0]-(feeds[-1] if feeds else 0)>8000:
            raise SimulatedWatchdogReset()
        pytest.fail('model did not expire')
    poll,stdin,stdout,device=Poll(),io.StringIO('\n'),io.StringIO(),SimpleNamespace(reply=lambda line:'frame\n')
    if stage=='poll': poll=SimpleNamespace(poll=blocked)
    elif stage=='read': stdin=SimpleNamespace(read=blocked)
    elif stage=='sample': device=SimpleNamespace(reply=blocked)
    else: stdout=SimpleNamespace(write=blocked)
    with pytest.raises(SimulatedWatchdogReset): UsbLoop(device,poll,stdin,stdout,lambda ms:None,ModelWdt()).step()
    assert now[0]==8001 and feeds==[]
