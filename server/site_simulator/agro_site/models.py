from datetime import datetime
from enum import Enum
from typing import Literal

from pydantic import BaseModel, ConfigDict


class Scenario(str, Enum):
    NORMAL = "normal"
    HOT_AND_DRY = "hot_and_dry"
    STALE = "stale"
    NOT_INSTALLED = "not_installed"
    SENSOR_ERROR = "sensor_error"
    MISSING_DATA = "missing_data"
    CONNECTION_ERROR = "connection_error"


class ScenarioRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    scenario: Scenario


class Zone(BaseModel):
    id: str = "zone-1"
    name: str = "Грядка томатов"


class Device(BaseModel):
    id: str = "simulator-1"
    name: str = "Симулятор на ПК"


class Reading(BaseModel):
    sensor_id: str
    device_id: str = "simulator-1"
    zone_id: str = "zone-1"
    metric: Literal["air_temperature", "air_humidity", "soil_temperature", "soil_moisture"]
    unit: Literal["celsius", "percent"]
    value: float | None
    measured_at: datetime | None
    quality: Literal["current", "stale", "error", "not_installed"]


class Snapshot(BaseModel):
    schema_version: Literal[1] = 1
    origin: Literal["simulator"] = "simulator"
    zone: Zone = Zone()
    device: Device = Device()
    scenario: Scenario
    generated_at: datetime
    readings: list[Reading]
    history: list[Reading]
