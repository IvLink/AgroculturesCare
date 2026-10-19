"""MicroPython drivers; no network, credentials, default calibration or fabricated readings."""
import math
from pico_recovery import RecoverySlot


def crc8_sht(data):
    crc = 0xFF
    for byte in data:
        crc ^= byte
        for _ in range(8):
            crc = ((crc << 1) ^ 0x31) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def calibration_valid(dry, wet):
    return (type(dry) is int and type(wet) is int and 0 <= dry <= 65535
            and 0 <= wet <= 65535 and abs(dry - wet) >= 1000)


def reading(unit, status, value=None):
    return {"unit": unit, "status": status, "value": value}


def checked(value, low, high):
    if type(value) not in (int, float) or not math.isfinite(value) or not low <= value <= high:
        raise ValueError("sensor_range")
    return round(value, 2)


def validate_sensor_config(address, rom, dry, wet):
    if type(address) is not int or address not in (0x44, 0x45):
        raise ValueError("sht_address")
    if (dry is not None or wet is not None) and not calibration_valid(dry, wet):
        raise ValueError("soil_calibration")
    if rom is not None and (not isinstance(rom, bytes) or len(rom) != 8 or rom[0] != 0x28):
        raise ValueError("ds18b20_rom")


class Sensors:
    def __init__(self, i2c, adc, ds, sleep_ms, address=0x44, rom=None, dry=None, wet=None,
                 one_wire_error=OSError, recover_i2c=None, recover_ds=None, recover_adc=None,
                 ticks_ms=None, ticks_diff=None, failure_limit=3, retry_ms=5000):
        validate_sensor_config(address, rom, dry, wet)
        self.i2c, self.adc, self.ds, self.sleep_ms = i2c, adc, ds, sleep_ms
        self.address, self.rom, self.dry, self.wet = address, rom, dry, wet
        self.ds_errors = (OSError, ValueError, one_wire_error)
        self.air_recovery = RecoverySlot(i2c, recover_i2c, ticks_ms, ticks_diff, failure_limit, retry_ms)
        self.ds_recovery = RecoverySlot(ds, recover_ds, ticks_ms, ticks_diff, failure_limit, retry_ms)
        self.adc_recovery = RecoverySlot(adc, recover_adc, ticks_ms, ticks_diff, failure_limit, retry_ms)

    def air(self):
        # A partial command must not turn a previous conversion into a fresh reading.
        if self.i2c.writeto(self.address, b"\x24\x00") != 2:  # High repeatability, no clock stretching.
            raise OSError("sht_command_not_acknowledged")
        self.sleep_ms(16)
        data = self.i2c.readfrom(self.address, 6)
        if len(data) != 6 or crc8_sht(data[:2]) != data[2] or crc8_sht(data[3:5]) != data[5]:
            raise ValueError("sht_crc")
        temperature = -45 + 175 * ((data[0] << 8) | data[1]) / 65535
        humidity = 100 * ((data[3] << 8) | data[4]) / 65535
        return checked(temperature, -40, 125), checked(humidity, 0, 100)

    def soil_temperature(self):
        roms = [rom for rom in self.ds.scan() if len(rom) == 8 and rom[0] == 0x28]
        if self.rom is not None:
            if self.rom not in roms:
                raise ValueError("ds18b20_missing")
            rom = self.rom
        elif len(roms) == 1:
            rom = roms[0]
        else:
            raise ValueError("ds18b20_missing_or_ambiguous")
        self.ds.convert_temp()
        self.sleep_ms(750)  # Full 12-bit conversion; DS18X20 checks scratchpad CRC.
        try:
            value = self.ds.read_temp(rom)
        except Exception as error:
            # The official MicroPython DS18X20 driver raises a plain Exception for bad CRC.
            # Translate only that exact driver condition, never MemoryError/unknown failures.
            if type(error) is Exception and str(error) == "CRC error":
                raise ValueError("ds18b20_crc")
            raise
        return checked(value, -55, 125)

    def soil_moisture(self):
        raw = self.adc.read_u16()  # Raw 12-bit ADC scaled by MicroPython to 0..65535.
        if type(raw) is not int or not 0 <= raw <= 65535:
            raise ValueError("adc_range")
        result = reading("percent", "uncalibrated")
        result.update(raw=raw, dry_raw=self.dry, wet_raw=self.wet)
        if raw in (0, 65535):
            result.update(status="error", dry_raw=None, wet_raw=None)
        elif self.dry is not None:
            percent = 100 * (raw - self.dry) / (self.wet - self.dry)
            result.update(status="ok", value=round(max(0, min(100, percent)), 2))
        return result

    def sample(self):
        result = {"air_temperature": reading("celsius", "error"),
                  "air_humidity": reading("percent", "error"),
                  "soil_temperature": reading("celsius", "error"),
                  "soil_moisture": dict(reading("percent", "error"), raw=None, dry_raw=None, wet_raw=None)}
        try:
            self.i2c = self.air_recovery.prepare()
            temperature, humidity = self.air()
            result["air_temperature"] = reading("celsius", "ok", temperature)
            result["air_humidity"] = reading("percent", "ok", humidity)
            self.air_recovery.succeeded()
        except (OSError, ValueError):
            self.air_recovery.failed()  # No same-request retry or cached value.
        try:
            self.ds = self.ds_recovery.prepare()
            result["soil_temperature"] = reading("celsius", "ok", self.soil_temperature())
            self.ds_recovery.succeeded()
        except self.ds_errors:
            self.ds_recovery.failed()
        try:
            self.adc = self.adc_recovery.prepare()
            result["soil_moisture"] = self.soil_moisture()
            if result["soil_moisture"]["status"] == "error":
                self.adc_recovery.failed()
            else:
                self.adc_recovery.succeeded()
        except (OSError, ValueError):
            self.adc_recovery.failed()
        return result
