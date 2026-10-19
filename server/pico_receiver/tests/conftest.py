"""CPU-only fixtures. No GPIO, USB, network or working telemetry.sqlite3 is accessed."""
import json
import sys
from collections import deque
from datetime import datetime, timedelta, timezone
from pathlib import Path
import pytest

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "firmware" / "pico_h"))
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from pico_device import Device
from pico_sensors import Sensors, crc8_sht

BOARD = "0011223344556677"
BOOT = "1" * 32
NONCE = "a" * 32
BASE = datetime(2026, 10, 19, 12, tzinfo=timezone.utc)


class Clock:
    def __init__(self):
        self.seconds, self.jump = 0.0, 0.0

    def monotonic(self):
        return self.seconds

    def utc(self):
        return BASE + timedelta(seconds=self.seconds + self.jump)

    def sleep_ms(self, ms):
        self.seconds += ms / 1000

    def sleep_us(self, us):
        self.seconds += us / 1000000

    def ticks_ms(self):
        return round(self.seconds * 1000) % (2**30)

    @staticmethod
    def ticks_diff(new, old):
        return ((new - old + 2**29) % (2**30)) - 2**29


class I2C:
    def __init__(self):
        temperature, humidity = b"\x66\x66", b"\x80\x00"
        self.data = temperature + bytes([crc8_sht(temperature)]) + humidity + bytes([crc8_sht(humidity)])
        self.calls = []

    def writeto(self, address, payload):
        self.calls.append(("write", address, payload))
        return len(payload)

    def readfrom(self, address, count):
        self.calls.append(("read", address, count))
        return self.data


class ADC:
    def __init__(self):
        self.raw = 30000

    def read_u16(self):
        return self.raw


class DS:
    def __init__(self):
        self.roms = [bytes.fromhex("2801020304050607")]
        self.calls, self.value = [], -3.25

    def scan(self):
        self.calls.append("scan")
        return self.roms

    def convert_temp(self):
        self.calls.append("convert")

    def read_temp(self, rom):
        self.calls.append(("read", rom))
        return self.value


class Port:
    def __init__(self, clock, device):
        self.clock, self.device = clock, device
        self.chunks, self.extra = deque(), []
        self.writes, self.resets = [], 0
        self.delay, self.disconnected = 0.02, False

    def reset_input_buffer(self):
        self.chunks.clear()
        self.resets += 1

    def write(self, request):
        self.writes.append(request)
        response = self.device.reply(request)
        data = b"\r\nMicroPython boot noise\r\n" + b"".join(self.extra) + (response.encode() if response else b"")
        self.chunks.extend(data[i:i+128] for i in range(0, len(data), 128))
        return len(request)

    def read(self, count):
        self.clock.seconds += self.delay
        if self.disconnected:
            raise OSError("USB unplugged (fixture)")
        return self.chunks.popleft() if self.chunks else b""


@pytest.fixture
def hardware():
    clock, i2c, adc, ds = Clock(), I2C(), ADC(), DS()
    sensors = Sensors(i2c, adc, ds, clock.sleep_ms)
    device = Device(BOARD, BOOT, sensors, lambda: 4000)
    return clock, i2c, adc, ds, sensors, device


@pytest.fixture
def payload():
    path = Path(__file__).resolve().parents[1] / "fixtures" / "uncalibrated-v1.jsonl"
    return json.loads(path.read_text(encoding="utf-8"))
