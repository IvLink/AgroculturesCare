"""Copy to a Pico H running official RP2 MicroPython, together with pico_*.py."""
import os
import select
import sys
import time
import machine
import onewire
import ds18x20
import pico_config as config
from pico_device import Device
from pico_sensors import Sensors
from pico_hardware import Hardware, maintenance_requested
from pico_runtime import UsbLoop, validate_config


def run():
    if maintenance_requested(machine, time.sleep_ms):
        return  # Do not arm WDT or start acquisition in physical service mode.
    # Invalid operator configuration must fail before starting a non-stoppable WDT.
    validate_config(config)
    watchdog = machine.WDT(timeout=config.WATCHDOG_TIMEOUT_MS) if config.WATCHDOG_ENABLED else None
    hardware = Hardware(machine, onewire, ds18x20, time, config.SHT35_ADDRESS, config.I2C_TIMEOUT_US)
    sensors = Sensors(
        hardware.i2c(), hardware.adc(), hardware.ds18b20(),
        time.sleep_ms, address=config.SHT35_ADDRESS, rom=config.DS18B20_ROM,
        dry=config.SOIL_DRY_RAW, wet=config.SOIL_WET_RAW, one_wire_error=onewire.OneWireError,
        recover_i2c=hardware.recover_i2c, recover_ds=hardware.recover_ds18b20, recover_adc=hardware.adc,
        ticks_ms=time.ticks_ms, ticks_diff=time.ticks_diff,
        failure_limit=config.RECOVERY_FAILURE_LIMIT, retry_ms=config.RECOVERY_RETRY_MS)
    device = Device(machine.unique_id().hex(), os.urandom(16).hex(), sensors, time.ticks_ms)
    poll = select.poll()
    poll.register(sys.stdin, select.POLLIN)
    UsbLoop(device, poll, sys.stdin, sys.stdout, time.sleep_ms, watchdog, select.POLLIN).run()


if __name__ == "__main__":
    run()
