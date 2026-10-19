"""Copy to a Pico H running official RP2 MicroPython, together with pico_*.py."""
import os
import select
import sys
import time
import machine
import onewire
import ds18x20
import pico_config as config
from pico_device import Device, RequestBuffer
from pico_sensors import Sensors


def run():
    sensors = Sensors(
        machine.I2C(0, sda=machine.Pin(0), scl=machine.Pin(1), freq=100000),
        machine.ADC(machine.Pin(26)), ds18x20.DS18X20(onewire.OneWire(machine.Pin(2))),
        time.sleep_ms, address=config.SHT35_ADDRESS, rom=config.DS18B20_ROM,
        dry=config.SOIL_DRY_RAW, wet=config.SOIL_WET_RAW, one_wire_error=onewire.OneWireError)
    device = Device(machine.unique_id().hex(), os.urandom(16).hex(), sensors, time.ticks_ms)
    poll = select.poll()
    poll.register(sys.stdin, select.POLLIN)
    buffer = RequestBuffer()
    while True:
        if not poll.poll(100):
            continue
        character = sys.stdin.read(1)
        if not character:
            continue
        line = buffer.feed(character)
        if line is not None:
            response = device.reply(line)
            if response is not None:
                sys.stdout.write(response)


if __name__ == "__main__":
    run()
