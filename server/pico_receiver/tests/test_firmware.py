import json
import pytest
from conftest import BOARD, BOOT, NONCE
from pico_device import Device, RequestBuffer, request_id_from
from pico_sensors import Sensors, crc8_sht
from agro_pico.protocol import parse_sample


def request(nonce=NONCE):
    return json.dumps({"protocol": "agro-pico", "version": 1, "type": "read", "request_id": nonce})


def test_sht_crc_known_datasheet_vector():
    assert crc8_sht(b"\xbe\xef") == 0x92


def test_actual_firmware_samples_only_after_request_and_host_accepts_exact_units(hardware):
    clock, i2c, adc, ds, sensors, device = hardware
    assert i2c.calls == ds.calls == []
    response = device.reply(request())
    sample = parse_sample(response.encode().rstrip(b"\n"), NONCE, BOARD)
    data = json.loads(sample.payload)
    assert (sample.board_id, sample.boot_id, sample.sequence) == (BOARD, BOOT, 0)
    assert data["readings"] == {
        "air_temperature": {"unit": "celsius", "status": "ok", "value": 25.0},
        "air_humidity": {"unit": "percent", "status": "ok", "value": 50.0},
        "soil_temperature": {"unit": "celsius", "status": "ok", "value": -3.25},
        "soil_moisture": {"unit": "percent", "status": "uncalibrated", "value": None,
                          "raw": 30000, "dry_raw": None, "wet_raw": None}}
    assert i2c.calls == [("write", 0x44, b"\x24\x00"), ("read", 0x44, 6)]
    assert ds.calls == ["scan", "convert", ("read", ds.roms[0])]
    assert clock.seconds == pytest.approx(0.766)
    assert json.loads(device.reply(request("b"*32)))["sequence"] == 1


@pytest.mark.parametrize("line", ["boot", "{}", "[]", "null", "x"*257,
    request().replace('"version": 1', '"version": true'), request().replace('"read"', '"write"'),
    request().replace(NONCE,"short"), request().replace("agro-pico", "other")])
def test_bad_commands_never_touch_sensors(hardware, line):
    _, i2c, _, ds, _, device = hardware
    assert device.reply(line) is None
    assert i2c.calls == ds.calls == []
    assert device.sequence == 0


def test_request_buffer_discards_oversize_suffix_and_recovers_next_line():
    buffer = RequestBuffer()
    emitted = [line for char in ("x"*257 + request() + "\n" + request() + "\r\n")
               if (line := buffer.feed(char)) is not None]
    assert emitted == [request()]
    assert request_id_from(emitted[0]) == NONCE


@pytest.mark.parametrize("data", [b"short", b"\x66\x66\x00\x80\x00\x00"])
def test_sht_crc_or_length_failure_is_null_not_zero_and_other_sensors_survive(hardware, data):
    _, i2c, _, _, sensors, _ = hardware
    i2c.data = data
    values = sensors.sample()
    assert values["air_temperature"] == {"unit": "celsius", "status": "error", "value": None}
    assert values["air_humidity"] == {"unit": "percent", "status": "error", "value": None}
    assert values["soil_temperature"]["value"] == -3.25
    assert values["soil_moisture"]["raw"] == 30000


@pytest.mark.parametrize("roms", [[], [b"\x10"*8], [b"\x28"*8, b"\x28"+b"\x01"*7]])
def test_missing_or_ambiguous_ds_does_not_pick_an_arbitrary_probe(hardware, roms):
    _, _, _, ds, sensors, _ = hardware
    ds.roms = roms
    values = sensors.sample()
    assert values["soil_temperature"] == {"unit": "celsius", "status": "error", "value": None}
    assert ds.calls == ["scan"]
    assert values["air_temperature"]["status"] == "ok"


def test_explicit_probe_rom_is_used_and_conversion_wait_precedes_read(hardware):
    clock, i2c, adc, ds, _, _ = hardware
    target = b"\x28"+b"\x02"*7
    ds.roms.append(target)
    values = Sensors(i2c, adc, ds, clock.sleep_ms, rom=target).sample()
    assert values["soil_temperature"]["status"] == "ok"
    assert ds.calls == ["scan", "convert", ("read", target)]
    assert clock.seconds >= 0.750


@pytest.mark.parametrize("value", [-127, float("nan"), float("inf"), True])
def test_ds_invalid_values_are_errors_not_measurements(hardware, value):
    _, _, _, ds, sensors, _ = hardware
    ds.value = value
    assert sensors.sample()["soil_temperature"]["value"] is None


@pytest.mark.parametrize("raw,expected", [(50000, 0), (30000, 66.67), (20000, 100), (10000, 100), (55000, 0)])
def test_soil_percentage_requires_explicit_calibration_and_retains_raw(hardware, raw, expected):
    clock, i2c, adc, ds, _, _ = hardware
    adc.raw = raw
    sensors = Sensors(i2c, adc, ds, clock.sleep_ms, dry=50000, wet=20000)
    device = Device(BOARD, BOOT, sensors, lambda: 42)
    data = json.loads(parse_sample(device.reply(request()).encode(), NONCE, BOARD).payload)
    assert data["readings"]["soil_moisture"] == {"unit":"percent", "status":"ok", "value":expected,
        "raw":raw, "dry_raw":50000, "wet_raw":20000}


@pytest.mark.parametrize("raw", [0,65535])
def test_adc_rails_do_not_become_a_fake_zero_or_full_soil_percentage(hardware, raw):
    _, _, adc, _, sensors, _ = hardware
    adc.raw = raw
    assert sensors.soil_moisture() == {"unit":"percent","status":"error","value":None,
                                     "raw":raw,"dry_raw":None,"wet_raw":None}


@pytest.mark.parametrize("dry,wet", [(1,None),(None,2),(50000,50000),(50000,49999),(True,20000),(-1,10000)])
def test_invalid_calibration_is_an_operator_error_not_a_default_percentage(hardware, dry, wet):
    clock, i2c, adc, ds, _, _ = hardware
    with pytest.raises(ValueError, match="soil_calibration"):
        Sensors(i2c, adc, ds, clock.sleep_ms, dry=dry, wet=wet)


def test_unrecoverable_sensor_failure_is_not_hidden(hardware, monkeypatch):
    _, _, _, _, sensors, _ = hardware
    def fail():
        raise MemoryError("fixture fatal")
    monkeypatch.setattr(sensors,"air",fail)
    with pytest.raises(MemoryError):
        sensors.sample()


def test_main_wires_the_selected_pins_and_usb_loop_with_host_fakes(hardware, monkeypatch):
    import importlib.util
    import io
    import sys
    from pathlib import Path
    from types import SimpleNamespace
    clock, i2c, adc, ds, _, _ = hardware
    calls=[]
    def i2c_factory(bus, **kwargs):
        calls.append(('i2c',bus,kwargs)); return i2c
    def adc_factory(pin):
        calls.append(('adc',pin)); return adc
    def wire_factory(pin):
        calls.append(('onewire',pin)); return 'wire'
    def ds_factory(wire):
        assert wire=='wire'; return ds
    fed=[]
    def wdt_factory(*,timeout):
        calls.append(('wdt',timeout))
        return SimpleNamespace(feed=lambda:fed.append(clock.ticks_ms()))
    def pin_factory(number,*args):
        if number==15:
            assert args==(0,1)
            calls.append(('maintenance',15))
            return SimpleNamespace(value=lambda:1)
        return number
    pin_factory.IN, pin_factory.PULL_UP = 0,1
    machine=SimpleNamespace(Pin=pin_factory,I2C=i2c_factory,ADC=adc_factory,WDT=wdt_factory,unique_id=lambda:bytes.fromhex(BOARD))
    monkeypatch.setitem(sys.modules,'machine',machine)
    monkeypatch.setitem(sys.modules,'onewire',SimpleNamespace(OneWire=wire_factory,OneWireError=OSError))
    monkeypatch.setitem(sys.modules,'ds18x20',SimpleNamespace(DS18X20=ds_factory))
    path=Path(__file__).resolve().parents[3]/'firmware'/'pico_h'/'main.py'
    spec=importlib.util.spec_from_file_location('pico_h_main_fixture',path)
    module=importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
    stdin,stdout=io.StringIO(request()+'\n'),io.StringIO()
    class Poll:
        def register(self,stream,event): assert stream is stdin and event==1
        def poll(self,timeout):
            assert timeout==100
            if stdin.tell()==len(stdin.getvalue()): raise KeyboardInterrupt()
            return [(0,1)]
    module.sys=SimpleNamespace(stdin=stdin,stdout=stdout)
    module.select=SimpleNamespace(poll=Poll,POLLIN=1)
    module.time=SimpleNamespace(sleep_ms=clock.sleep_ms,ticks_ms=clock.ticks_ms,ticks_diff=clock.ticks_diff)
    module.os=SimpleNamespace(urandom=lambda n:bytes.fromhex(BOOT))
    with pytest.raises(KeyboardInterrupt): module.run()
    assert calls==[('maintenance',15),('wdt',8000),('i2c',0,{'sda':0,'scl':1,'freq':100000,'timeout':50000}),('adc',26),('onewire',2)]
    assert len(fed)==len(stdin.getvalue())
    assert fed[-1]>=766
    assert parse_sample(stdout.getvalue().encode().strip(),NONCE,BOARD).sequence==0


def test_official_ds_crc_exception_does_not_take_down_other_sensors(hardware,monkeypatch):
    _, _, _, ds, sensors, _ = hardware
    def fail(rom): raise Exception('CRC error')
    monkeypatch.setattr(ds,'read_temp',fail)
    data=sensors.sample()
    assert data['soil_temperature']=={'unit':'celsius','status':'error','value':None}
    assert data['air_temperature']['value']==25.0


def test_official_onewire_error_is_isolated_but_unknown_errors_propagate(hardware,monkeypatch):
    clock, i2c, adc, ds, _, _ = hardware
    class OneWireError(Exception): pass
    sensors=Sensors(i2c,adc,ds,clock.sleep_ms,one_wire_error=OneWireError)
    def disconnected(): raise OneWireError()
    monkeypatch.setattr(ds,'convert_temp',disconnected)
    assert sensors.sample()['soil_temperature']['status']=='error'
    def unknown(): raise RuntimeError('programming failure')
    monkeypatch.setattr(ds,'convert_temp',unknown)
    with pytest.raises(RuntimeError,match='programming failure'): sensors.sample()
