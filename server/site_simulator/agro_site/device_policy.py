"""Explicit operator policy. No simulator/agronomic defaults and no remote editing endpoint."""
import hashlib
import json
from pathlib import Path
from pydantic import BaseModel, ConfigDict, Field, model_validator
from typing import Literal
from .event_rules import EventRule


class SoilCalibration(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    dry_raw: int = Field(ge=0, le=65535)
    wet_raw: int = Field(ge=0, le=65535)

    @model_validator(mode="after")
    def separated(self):
        if abs(self.dry_raw - self.wet_raw) < 1000:
            raise ValueError("Calibration endpoints are too close")
        return self


class ThresholdPolicy(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True, allow_inf_nan=False)
    id: Literal["overheat", "cold_soil", "dry_soil"]
    threshold: float
    recovery_threshold: float
    activation_seconds: int = Field(ge=1, le=86400)
    recovery_seconds: int = Field(ge=1, le=86400)
    calibration: SoilCalibration | None = None

    @model_validator(mode="after")
    def valid_thresholds(self):
        low, high = {"overheat": (-40, 125), "cold_soil": (-55, 125), "dry_soil": (0, 100)}[self.id]
        if not all(low <= value <= high for value in (self.threshold, self.recovery_threshold)):
            raise ValueError("Threshold outside sensor range")
        if not (self.recovery_threshold < self.threshold if self.id == "overheat" else self.recovery_threshold > self.threshold):
            raise ValueError("Recovery must provide hysteresis")
        if (self.id == "dry_soil") != (self.calibration is not None):
            raise ValueError("Only dry_soil requires the actual calibration endpoints")
        return self

    def rule(self):
        metric, unit, direction = {"overheat": ("air_temperature", "celsius", "high"),
            "cold_soil": ("soil_temperature", "celsius", "low"),
            "dry_soil": ("soil_moisture", "percent", "low")}[self.id]
        return EventRule(self.id, metric, unit, direction, self.threshold, self.recovery_threshold,
                         self.activation_seconds, self.recovery_seconds)


class UsbPolicy(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    timeout_seconds: int = Field(ge=15, le=86400)
    activation_seconds: int = Field(ge=1, le=86400)
    recovery_seconds: int = Field(ge=1, le=86400)


class DevicePolicy(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    version: Literal[1]
    board_id: str = Field(pattern=r"^(?:[0-9a-f]{2}){8,16}$")
    rules: list[ThresholdPolicy] = Field(max_length=3)
    usb: UsbPolicy | None = None
    push_enabled: bool = False

    @model_validator(mode="before")
    @classmethod
    def integer_version(cls, data):
        if isinstance(data, dict) and type(data.get("version")) is not int:
            raise ValueError("Policy version must be an integer")
        return data

    @model_validator(mode="after")
    def unique_rules(self):
        if len({rule.id for rule in self.rules}) != len(self.rules):
            raise ValueError("Duplicate rule IDs")
        if not self.rules and self.usb is None:
            raise ValueError("Policy must explicitly enable at least one rule")
        return self

    @property
    def fingerprint(self):
        # Delivery opt-out may change on restart without rewriting episode thresholds/identity.
        canonical = json.dumps(self.model_dump(exclude={"push_enabled"}), sort_keys=True, separators=(",", ":"))
        return hashlib.sha256(canonical.encode()).hexdigest()


def load_policy(path, board_id):
    if path is None:
        return None
    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError("Duplicate policy key")
            result[key] = value
        return result
    data = json.loads(Path(path).read_text(encoding="utf-8"), object_pairs_hook=unique)
    policy = DevicePolicy.model_validate(data)
    if policy.board_id != board_id:
        raise ValueError("Policy board does not match acquisition board")
    return policy
