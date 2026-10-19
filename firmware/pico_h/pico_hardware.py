"""Fixed Pico H pin wiring. Dependencies are passed explicitly for CPU-only tests."""
from pico_recovery import clear_i2c


def maintenance_requested(machine, sleep_ms):
    # Optional GP15 -> GND jumper on a COLD boot. No output drive and no sensor initialization.
    pin = machine.Pin(15, machine.Pin.IN, machine.Pin.PULL_UP)
    if pin.value():
        return False
    sleep_ms(20)  # Do not mistake the pull-up/connector's initial settling for a held jumper.
    return pin.value() == 0


class Hardware:
    def __init__(self, machine, onewire, ds18x20, time, address, i2c_timeout_us):
        self.machine, self.onewire, self.ds18x20, self.time = machine, onewire, ds18x20, time
        self.address, self.i2c_timeout_us = address, i2c_timeout_us

    def i2c(self):
        return self.machine.I2C(0, sda=self.machine.Pin(0), scl=self.machine.Pin(1),
                                freq=100000, timeout=self.i2c_timeout_us)

    def adc(self):
        return self.machine.ADC(self.machine.Pin(26))

    def ds18b20(self):
        return self.ds18x20.DS18X20(self.onewire.OneWire(self.machine.Pin(2)))

    def recover_i2c(self):
        clear_i2c(self.machine, self.time.sleep_us)
        try:
            bus = self.i2c()  # Re-select the I2C peripheral after GPIO bus clear.
            if bus.writeto(self.address, b"\x30\xa2") != 2:  # SHT3x soft reset, not a measurement.
                raise OSError("sht_reset_not_acknowledged")
            self.time.sleep_ms(15)
            return bus
        except BaseException:
            # Cleanup must never convert an original fatal error into a recoverable I/O error.
            for number in (0, 1):
                try:
                    self.machine.Pin(number).init(self.machine.Pin.IN, self.machine.Pin.PULL_UP)
                except (OSError, ValueError):
                    pass
            raise

    def recover_ds18b20(self):
        pin = self.machine.Pin(2)
        pin.init(self.machine.Pin.OPEN_DRAIN, self.machine.Pin.PULL_UP, value=1)
        self.time.sleep_ms(1)
        wire = self.onewire.OneWire(pin)
        wire.reset(True)  # Presence is required; never substitute another ROM.
        return self.ds18x20.DS18X20(wire)
