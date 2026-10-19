package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

data class SensorReading(
    val metric: GreenhouseMetric,
    val value: Double?,
    val measuredAt: Instant?,
    val status: SensorStatus,
    val sensorId: String? = null,
    val deviceId: String? = null,
    val zoneId: String? = null,
    val raw: Int? = null,
    val dryRaw: Int? = null,
    val wetRaw: Int? = null,
)
