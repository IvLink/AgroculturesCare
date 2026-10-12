from dataclasses import dataclass


@dataclass(frozen=True)
class EventRule:
    id: str
    metric: str
    unit: str
    direction: str
    threshold: float
    recovery_threshold: float
    activation_seconds: int = 30
    recovery_seconds: int = 15
    max_gap_seconds: int = 15

    def breached(self, value: float) -> bool:
        return value >= self.threshold if self.direction == "high" else value <= self.threshold

    def recovered(self, value: float) -> bool:
        return value <= self.recovery_threshold if self.direction == "high" else value >= self.recovery_threshold


# Deliberately test settings, not calibrated agricultural thresholds.
TEST_RULES = (
    EventRule("overheat", "air_temperature", "celsius", "high", 30.0, 28.0),
    EventRule("cold_soil", "soil_temperature", "celsius", "low", 10.0, 12.0),
    EventRule("dry_soil", "soil_moisture", "percent", "low", 20.0, 25.0),
)
