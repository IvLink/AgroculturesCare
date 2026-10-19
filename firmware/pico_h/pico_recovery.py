"""Bounded, per-resource recovery. No timers/IRQs feed the hardware watchdog here."""


class RecoverySlot:
    def __init__(self, resource, rebuild=None, ticks_ms=None, ticks_diff=None,
                 failure_limit=3, retry_ms=5000):
        if type(failure_limit) is not int or not 1 <= failure_limit <= 10:
            raise ValueError("recovery_failure_limit")
        if type(retry_ms) is not int or not 1000 <= retry_ms <= 60000:
            raise ValueError("recovery_retry_ms")
        if rebuild is not None and (not callable(rebuild) or not callable(ticks_ms) or not callable(ticks_diff)):
            raise ValueError("recovery_clock_or_factory")
        self.resource, self.rebuild = resource, rebuild
        self.ticks_ms, self.ticks_diff = ticks_ms, ticks_diff
        self.failure_limit, self.retry_ms = failure_limit, retry_ms
        self.failures, self.last_attempt = 0, None

    def prepare(self):
        if self.rebuild is not None and self.failures >= self.failure_limit:
            now = self.ticks_ms()
            elapsed = None if self.last_attempt is None else self.ticks_diff(now, self.last_attempt)
            # A negative difference after a very long idle is not a reason to suppress recovery indefinitely.
            if elapsed is None or elapsed < 0 or elapsed >= self.retry_ms:
                self.last_attempt = now
                self.resource = None  # A failed rebuild must not leave the old bus usable.
                resource = self.rebuild()
                if resource is None:
                    raise RuntimeError("recovery_factory_returned_none")
                self.resource = resource
        if self.resource is None:
            raise OSError("recovery_wait")
        return self.resource

    def failed(self):
        self.failures = min(self.failure_limit, self.failures + 1)

    def succeeded(self):
        self.failures = 0


def clear_i2c(machine, sleep_us):
    """GP0/GP1 only: at most nine clocks and one STOP; never drive either line high."""
    sda = machine.Pin(0, machine.Pin.OPEN_DRAIN, machine.Pin.PULL_UP, value=1)
    scl = None
    try:
        scl = machine.Pin(1, machine.Pin.OPEN_DRAIN, machine.Pin.PULL_UP, value=1)

        def wait_high(pin):
            # Count-bound as well as timed: even a broken ticks counter cannot make this infinite.
            for _ in range(100):
                if pin.value():
                    return
                sleep_us(10)
            raise OSError("i2c_scl_held_low")

        wait_high(scl)
        for _ in range(9):
            if sda.value():
                break
            scl.value(0)
            sleep_us(5)
            scl.value(1)
            wait_high(scl)
            sleep_us(5)
        # Generate a STOP without changing SDA while SCL is driven high.
        scl.value(0)
        sda.value(0)
        sleep_us(5)
        scl.value(1)
        wait_high(scl)
        sleep_us(5)
        sda.value(1)
        sleep_us(5)
        if not sda.value() or not scl.value():
            raise OSError("i2c_bus_not_released")
    except BaseException:
        for pin in (sda, scl):
            if pin is not None:
                try:
                    pin.init(machine.Pin.IN, machine.Pin.PULL_UP)
                except (OSError, ValueError):
                    pass  # Preserve the original failure, especially MemoryError/unknown fatal errors.
        raise
    else:
        # RP2 I2C has no assumed deinit API. Pin.init removes the alternate function.
        sda.init(machine.Pin.IN, machine.Pin.PULL_UP)
        if scl is not None:
            scl.init(machine.Pin.IN, machine.Pin.PULL_UP)
