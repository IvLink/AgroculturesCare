import math
from datetime import datetime, timedelta

from .models import Reading, Scenario


def simulate(scenario: Scenario, now: datetime) -> list[Reading]:
    """A frame is explicitly simulated, and every value uses its actual measurement time."""
    wave = math.sin(now.timestamp() / 120.0)
    values = {
        "air_temperature": 24.5 + wave,
        "air_humidity": 67.0 - wave * 2,
        "soil_temperature": 19.2 + wave * 0.3,
        "soil_moisture": 42.0 - wave,
    }
    if scenario == Scenario.HOT_AND_DRY:
        values.update(air_temperature=35.0 + wave, air_humidity=39.0,
                      soil_temperature=26.0, soil_moisture=18.0)
    if scenario == Scenario.COLD_SOIL:
        values["soil_temperature"] = 7.0
    if scenario == Scenario.THRESHOLD_WOBBLE:
        values.update(air_temperature=29.0 + wave * 0.4, soil_moisture=22.0)
    measured_at = now - timedelta(hours=5) if scenario == Scenario.STALE else now
    readings = []
    for metric, value in values.items():
        quality = "stale" if scenario == Scenario.STALE else "current"
        timestamp = measured_at
        if scenario == Scenario.NOT_INSTALLED and metric == "soil_moisture":
            quality, value, timestamp = "not_installed", None, None
        if scenario == Scenario.SENSOR_ERROR and metric == "air_humidity":
            quality, value = "error", None
        if scenario == Scenario.EVENT_SENSOR_ERROR and metric == "air_temperature":
            quality, value = "error", None
        readings.append(Reading(sensor_id=f"sensor-{metric}", metric=metric,
                                unit="celsius" if "temperature" in metric else "percent",
                                value=None if value is None else round(value, 1),
                                measured_at=timestamp, quality=quality))
    return readings
