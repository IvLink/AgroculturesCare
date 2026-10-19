"""Pico H, 3.3 V only. Replace calibration with measurements from YOUR sensor/soil."""
SHT35_ADDRESS = 0x44  # Set 0x45 only if the actual module uses its alternate address.
DS18B20_ROM = None  # Optional bytes.fromhex('...'); otherwise exactly one DS18B20 is required.
SOIL_DRY_RAW = None
SOIL_WET_RAW = None
