"""USB loop progress is the watchdog heartbeat; sensor success/host presence are not."""
from pico_device import RequestBuffer
from pico_sensors import validate_sensor_config


def validate_config(config):
    validate_sensor_config(config.SHT35_ADDRESS, config.DS18B20_ROM, config.SOIL_DRY_RAW, config.SOIL_WET_RAW)
    if type(config.WATCHDOG_ENABLED) is not bool:
        raise ValueError("watchdog_enabled")
    for value, low, high, reason in (
        (config.WATCHDOG_TIMEOUT_MS, 4000, 8388, "watchdog_timeout_ms"),
        (config.I2C_TIMEOUT_US, 1000, 100000, "i2c_timeout_us"),
        (config.RECOVERY_FAILURE_LIMIT, 1, 10, "recovery_failure_limit"),
        (config.RECOVERY_RETRY_MS, 1000, 60000, "recovery_retry_ms"),
    ):
        if type(value) is not int or not low <= value <= high:
            raise ValueError(reason)


class UsbLoop:
    def __init__(self, device, poll, stdin, stdout, sleep_ms, watchdog=None, pollin=1):
        self.device, self.poll, self.stdin, self.stdout = device, poll, stdin, stdout
        self.sleep_ms, self.watchdog = sleep_ms, watchdog
        self.pollin = pollin
        self.buffer = RequestBuffer()

    def step(self):
        events = self.poll.poll(100)
        if any(event[1] & self.pollin for event in events):
            character = self.stdin.read(1)
            if not character:
                self.sleep_ms(10)  # EOF/HUP must not turn into a busy loop.
            else:
                line = self.buffer.feed(character)
                if line is not None:
                    response = self.device.reply(line)
                    if response is not None:
                        written = self.stdout.write(response)
                        if written is not None and written != len(response):
                            raise OSError("incomplete_usb_write")
        elif events:
            self.sleep_ms(10)  # HUP/ERR without POLLIN does not justify a blocking read.
        # Never in finally, a timer, a recovery callback or between sensor operations.
        # A blocked read/conversion/write cannot keep the watchdog fed.
        if self.watchdog is not None:
            self.watchdog.feed()

    def run(self):
        while True:
            self.step()
