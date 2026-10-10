package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

data class GreenhouseSample(
    val metric: GreenhouseMetric,
    val measuredAt: Instant,
    val value: Double?,
)
