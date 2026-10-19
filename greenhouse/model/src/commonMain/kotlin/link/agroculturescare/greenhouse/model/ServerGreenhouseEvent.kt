package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

/** A durable server-confirmed episode, not an immediate client threshold check. */
data class ServerGreenhouseEvent(
    val id: String,
    val zoneId: String,
    val deviceId: String,
    val sensorId: String,
    val metric: GreenhouseMetric?,
    val unit: String?,
    val rule: GreenhouseEvent,
    val state: ServerEventStatus,
    val startedAt: Instant,
    val activatedAt: Instant,
    val recoveredAt: Instant?,
    val lastMeasuredAt: Instant,
    val lastValue: Double?,
    val quality: ServerEventDataQuality,
    val threshold: Double?,
    val recoveryThreshold: Double?,
    val activationSeconds: Int,
    val recoverySeconds: Int,
)
