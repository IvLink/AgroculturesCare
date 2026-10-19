"""Pico H, 3.3 V only. Replace calibration with measurements from YOUR sensor/soil."""
SHT35_ADDRESS = 0x44  # Set 0x45 only if the actual module uses its alternate address.
DS18B20_ROM = None  # Optional bytes.fromhex('...'); otherwise exactly one DS18B20 is required.
SOIL_DRY_RAW = None
SOIL_WET_RAW = None

# RP2040 hardware WDT cannot be stopped once enabled. Disable BEFORE boot for maintenance/REPL.
WATCHDOG_ENABLED = True
WATCHDOG_TIMEOUT_MS = 8000  # RP2040 maximum is 8388 ms; not the host freshness deadline.
I2C_TIMEOUT_US = 50000
RECOVERY_FAILURE_LIMIT = 3
RECOVERY_RETRY_MS = 5000
