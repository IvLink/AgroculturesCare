package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

data class SensorReading(
    val metric: GreenhouseMetric,
    val value: Double?,
    val measuredAt: Instant?,
    val status: SensorStatus,
)
