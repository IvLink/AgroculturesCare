from datetime import datetime
from enum import Enum
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class Scenario(str, Enum):
    NORMAL = "normal"
    HOT_AND_DRY = "hot_and_dry"
    STALE = "stale"
    NOT_INSTALLED = "not_installed"
    SENSOR_ERROR = "sensor_error"
    MISSING_DATA = "missing_data"
    CONNECTION_ERROR = "connection_error"
    COLD_SOIL = "cold_soil"
    THRESHOLD_WOBBLE = "threshold_wobble"
    EVENT_SENSOR_ERROR = "event_sensor_error"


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


class EventRecord(BaseModel):
    id: str
    zone_id: str
    device_id: str
    sensor_id: str
    metric: str
    unit: str
    rule: Literal["overheat", "cold_soil", "dry_soil"]
    state: Literal["active", "recovered"]
    started_at: datetime
    activated_at: datetime
    recovered_at: datetime | None = None
    last_measured_at: datetime
    last_value: float
    data_quality: Literal["current", "unknown"] = "current"
    threshold: float
    recovery_threshold: float
    activation_seconds: int
    recovery_seconds: int


class Snapshot(BaseModel):
    schema_version: Literal[1] = 1
    origin: Literal["simulator"] = "simulator"
    zone: Zone = Zone()
    device: Device = Device()
    scenario: Scenario
    generated_at: datetime
    readings: list[Reading]
    history: list[Reading]
    events: list[EventRecord] = Field(default_factory=list)
    history_hours: int = 24
    history_bucket_seconds: int = 300
