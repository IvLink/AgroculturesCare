"""CPU-only firmware recovery contracts: simulated GPIO/time, never physical hardware."""
import io
import json
from types import SimpleNamespace
import pytest
from conftest import BOARD, BOOT, NONCE, Clock, I2C, ADC, DS
from pico_device import Device
from pico_sensors import Sensors
from pico_recovery import RecoverySlot, clear_i2c
from pico_hardware import Hardware
from pico_runtime import UsbLoop, validate_config
from agro_pico.protocol import parse_sample
from test_firmware import request


def configuration(**changes):
    return SimpleNamespace(**{**dict(SHT35_ADDRESS=0x44, DS18B20_ROM=None, SOIL_DRY_RAW=None, SOIL_WET_RAW=None,
        WATCHDOG_ENABLED=True, WATCHDOG_TIMEOUT_MS=8000, I2C_TIMEOUT_US=50000,
        RECOVERY_FAILURE_LIMIT=3, RECOVERY_RETRY_MS=5000), **changes})


def test_slot_waits_for_consecutive_failures_and_rebuilds_only_on_next_prepare():
    clock, original, rebuilt = Clock(), object(), object()
    attempts=[]
    slot=RecoverySlot(original,lambda:attempts.append(clock.ticks_ms()) or rebuilt,clock.ticks_ms,clock.ticks_diff)
    for _ in range(2):
        assert slot.prepare() is original
        slot.failed()
        assert attempts==[]
    slot.succeeded()
    assert slot.failures==0
    for _ in range(3): slot.failed()
    assert attempts==[]  # The failed request itself is never retried.
    assert slot.prepare() is rebuilt and attempts==[0]
    slot.succeeded()
    assert slot.prepare() is rebuilt and attempts==[0]


def test_failed_rebuild_discards_old_handle_and_rate_limits_repeated_requests():
    now=[0]
    attempts=[]
    def unavailable():
        attempts.append(now[0]); raise OSError('fixture bus held low')
    slot=RecoverySlot(object(),unavailable,lambda:now[0],Clock.ticks_diff)
    for _ in range(3): slot.failed()
    with pytest.raises(OSError): slot.prepare()
    assert slot.resource is None
    for tick in (0,1,1000,4999):
        now[0]=tick
        with pytest.raises(OSError,match='recovery_wait'): slot.prepare()
    assert attempts==[0]
    now[0]=5000
    with pytest.raises(OSError): slot.prepare()
    assert attempts==[0,5000]


def test_recovery_cooldown_survives_ticks_wrap_and_long_idle():
    now=[2**30-2000]
    attempts=[]
    def fail(): attempts.append(now[0]); raise OSError()
    slot=RecoverySlot(object(),fail,lambda:now[0],Clock.ticks_diff)
    for _ in range(3): slot.failed()
    with pytest.raises(OSError): slot.prepare()
    now[0]=2999
    with pytest.raises(OSError,match='recovery_wait'): slot.prepare()
    now[0]=3000
    with pytest.raises(OSError): slot.prepare()
    assert len(attempts)==2
    now[0]=(now[0]+2**29+1) % (2**30)
    with pytest.raises(OSError): slot.prepare()
    assert len(attempts)==3


@pytest.mark.parametrize('failure',[MemoryError('fixture fatal'),RuntimeError('fixture programmer error'),KeyboardInterrupt()])
def test_unknown_or_fatal_rebuild_errors_are_not_hidden(failure):
    def fail(): raise failure
    slot=RecoverySlot(object(),fail,lambda:0,Clock.ticks_diff)
    for _ in range(3): slot.failed()
    with pytest.raises(type(failure)): slot.prepare()
    assert slot.resource is None


def test_empty_factory_result_is_fatal_not_a_successful_recovery():
    slot=RecoverySlot(object(),lambda:None,lambda:0,Clock.ticks_diff)
    for _ in range(3): slot.failed()
    with pytest.raises(RuntimeError,match='factory_returned_none'): slot.prepare()


def test_sht_crc_failure_recovers_next_request_without_replaying_a_prior_measurement():
    clock, broken, adc, ds, healthy = Clock(), I2C(), ADC(), DS(), I2C()
    broken.data=b'bad crc'
    recoveries=[]
    sensors=Sensors(broken,adc,ds,clock.sleep_ms,recover_i2c=lambda:recoveries.append(True) or healthy,
        ticks_ms=clock.ticks_ms,ticks_diff=clock.ticks_diff)
    device=Device(BOARD,BOOT,sensors,clock.ticks_ms)
    for _ in range(3):
        value=json.loads(device.reply(request()))['readings']
        assert value['air_temperature']['value'] is value['air_humidity']['value'] is None
        assert value['air_temperature']['status']=='error'
        assert value['soil_temperature']['value']==-3.25 and value['soil_moisture']['raw']==30000
        assert recoveries==[]
    data=json.loads(parse_sample(device.reply(request('b'*32)).encode(),'b'*32,BOARD).payload)
    assert recoveries==[True]
    assert data['firmware']=='0.2.0' and data['sequence']==3 and data['request_id']=='b'*32
    assert data['boot_id']==BOOT  # Local recovery is not a fabricated board reboot.
    assert data['readings']['air_temperature']['value']==25.0
    assert healthy.calls==[('write',0x44,b'\x24\x00'),('read',0x44,6)]


@pytest.mark.parametrize('acknowledged',[0,1,None])
def test_partial_measurement_command_never_reads_a_possible_old_conversion(acknowledged):
    class ShortCommand(I2C):
        def writeto(self,address,payload): return acknowledged
        def readfrom(self,*args): pytest.fail('must not read after incomplete command')
    values=Sensors(ShortCommand(),ADC(),DS(),Clock().sleep_ms).sample()
    assert values['air_temperature']['value'] is values['air_humidity']['value'] is None
    assert values['air_temperature']['status']=='error' and values['soil_temperature']['value']==-3.25


def test_failed_air_recovery_does_not_touch_old_bus_or_other_sensors():
    clock, broken, ds, adc = Clock(), I2C(), DS(), ADC()
    broken.data=b'invalid'
    now=[0]; attempts=[]
    def recover(): attempts.append(now[0]); raise OSError('fixture stuck bus')
    sensors=Sensors(broken,adc,ds,clock.sleep_ms,recover_i2c=recover,ticks_ms=lambda:now[0],ticks_diff=Clock.ticks_diff)
    for _ in range(3): sensors.sample()
    before=list(broken.calls)
    for _ in range(8):
        values=sensors.sample()
        assert values['air_temperature']['status']=='error' and values['air_temperature']['value'] is None
        assert values['soil_temperature']['value']==-3.25 and values['soil_moisture']['raw']==30000
    assert attempts==[0] and broken.calls==before
    now[0]=5000; sensors.sample()
    assert attempts==[0,5000]


def test_onewire_reinitialization_preserves_explicit_rom_not_an_arbitrary_replacement():
    clock, broken, other = Clock(), DS(), DS()
    target=broken.roms[0]
    broken.roms=[]; other.roms=[b'\x28'+b'\x02'*7]
    attempts=[]
    sensors=Sensors(I2C(),ADC(),broken,clock.sleep_ms,rom=target,
        recover_ds=lambda:attempts.append(True) or other,ticks_ms=clock.ticks_ms,ticks_diff=clock.ticks_diff)
    for _ in range(3): assert sensors.sample()['soil_temperature']['status']=='error'
    assert attempts==[]
    value=sensors.sample()
    assert attempts==[True] and value['soil_temperature']['status']=='error'
    assert value['air_temperature']['value']==25.0
    assert other.calls==['scan']
    other.roms=[target]; other.value=12.75
    assert sensors.sample()['soil_temperature']['value']==12.75


def test_adc_reinitialization_retains_actual_configured_calibration():
    clock, broken, restored = Clock(), ADC(), ADC()
    broken.raw=0; restored.raw=35000
    calls=[]
    sensors=Sensors(I2C(),broken,DS(),clock.sleep_ms,dry=50000,wet=20000,
        recover_adc=lambda:calls.append(True) or restored,ticks_ms=clock.ticks_ms,ticks_diff=clock.ticks_diff)
    for _ in range(3):
        soil=sensors.sample()['soil_moisture']
        assert soil['status']=='error' and soil['raw']==0 and soil['value'] is None
    assert calls==[]
    soil=sensors.sample()['soil_moisture']
    assert calls==[True]
    assert soil==dict(unit='percent',status='ok',value=50.0,raw=35000,dry_raw=50000,wet_raw=20000)


@pytest.mark.parametrize('changes',[
    {'WATCHDOG_ENABLED':1},{'WATCHDOG_TIMEOUT_MS':8389},{'WATCHDOG_TIMEOUT_MS':True},{'WATCHDOG_TIMEOUT_MS':3999},
    {'I2C_TIMEOUT_US':0},{'I2C_TIMEOUT_US':100001},{'RECOVERY_FAILURE_LIMIT':0},{'RECOVERY_FAILURE_LIMIT':True},
    {'RECOVERY_RETRY_MS':999},{'RECOVERY_RETRY_MS':60001},{'SHT35_ADDRESS':True},
    {'SOIL_DRY_RAW':50000,'SOIL_WET_RAW':None},{'DS18B20_ROM':b'wrong'},
])
def test_invalid_runtime_configuration_fails_before_starting_a_watchdog(changes):
    with pytest.raises(ValueError): validate_config(configuration(**changes))


def test_valid_maintenance_configuration_does_not_disable_sensor_recovery():
    validate_config(configuration(WATCHDOG_ENABLED=False))
    validate_config(configuration(WATCHDOG_TIMEOUT_MS=8388,I2C_TIMEOUT_US=100000,RECOVERY_FAILURE_LIMIT=1))


class Poll:
    def __init__(self,events=((0,1),)): self.events=events
    def poll(self,timeout):
        assert timeout==100
        return self.events


class Watchdog:
    def __init__(self): self.feeds=0
    def feed(self): self.feeds+=1


def test_idle_disconnected_usb_and_hup_keep_live_loop_fed_without_sampling():
    class NoRead:
        def read(self,count): pytest.fail('HUP/no input must not read')
    class NoReply:
        def reply(self,line): pytest.fail('must not sample without a challenge')
    clock,wdt=Clock(),Watchdog()
    loop=UsbLoop(NoReply(),Poll(events=()),NoRead(),io.StringIO(),clock.sleep_ms,wdt)
    for _ in range(100): loop.step()
    loop.poll=Poll(events=((0,16),))  # POLLHUP, not POLLIN.
    for _ in range(100): loop.step()
    assert wdt.feeds==200 and clock.seconds==pytest.approx(1)


def test_eof_is_rate_limited_and_malformed_commands_do_not_sample():
    class NoReply:
        def reply(self,line):
            assert line=='boot noise'
            return None
    clock,wdt,output=Clock(),Watchdog(),io.StringIO()
    stdin=io.StringIO('boot noise\n')
    loop=UsbLoop(NoReply(),Poll(),stdin,output,clock.sleep_ms,wdt)
    for _ in range(len(stdin.getvalue())+1): loop.step()
    assert output.getvalue()=='' and clock.seconds==pytest.approx(0.01)
    assert wdt.feeds==len(stdin.getvalue())+1


def test_recoverable_sensor_errors_produce_explicit_nulls_and_do_not_starve_watchdog(hardware):
    clock,i2c,adc,ds,_,device=hardware
    i2c.data=b'bad'; ds.roms=[]; adc.raw=65535
    stdin,stdout=io.StringIO(request()+'\n'),io.StringIO()
    wdt=Watchdog()
    loop=UsbLoop(device,Poll(),stdin,stdout,clock.sleep_ms,wdt)
    for _ in range(len(stdin.getvalue())): loop.step()
    parsed=json.loads(parse_sample(stdout.getvalue().encode(),NONCE,BOARD).payload)
    assert all(value['status']=='error' and value['value'] is None for value in parsed['readings'].values())
    assert wdt.feeds==len(stdin.getvalue())


@pytest.mark.parametrize('stage',['poll','read','sample','write'])
def test_io_or_fatal_failure_does_not_feed_watchdog_in_exception_path(stage):
    def fail(*args): raise MemoryError('fixture fatal at '+stage)
    wdt=Watchdog()
    device=SimpleNamespace(reply=lambda line:'response\n')
    poll,stdin,stdout=Poll(),io.StringIO('\n'),io.StringIO()
    if stage=='poll': poll=SimpleNamespace(poll=fail)
    elif stage=='read': stdin=SimpleNamespace(read=fail)
    elif stage=='sample': device=SimpleNamespace(reply=fail)
    else: stdout=SimpleNamespace(write=fail)
    with pytest.raises(MemoryError): UsbLoop(device,poll,stdin,stdout,lambda ms:None,wdt).step()
    assert wdt.feeds==0


def test_partial_usb_output_is_not_reported_as_healthy_loop_progress():
    wdt=Watchdog()
    loop=UsbLoop(SimpleNamespace(reply=lambda line:'frame\n'),Poll(),io.StringIO('\n'),
        SimpleNamespace(write=lambda response:len(response)-1),lambda ms:None,wdt)
    with pytest.raises(OSError,match='incomplete_usb_write'): loop.step()
    assert wdt.feeds==0
