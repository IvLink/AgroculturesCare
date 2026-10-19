package link.agroculturescare.mapper

import link.agroculturescare.data.remote.SiteEventResponse
import link.agroculturescare.greenhouse.model.*
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds

internal fun SiteEventResponse.toDomain(expectedZone: String, expectedDevice: String, generated: Instant,
    readings: List<SensorReading>): ServerGreenhouseEvent {
    require(id.isNotBlank() && zoneId == expectedZone && deviceId == expectedDevice && sensorId.isNotBlank())
    val type = when (rule) {
        "overheat" -> GreenhouseEvent.OVERHEAT
        "cold_soil" -> GreenhouseEvent.COLD_SOIL
        "dry_soil" -> GreenhouseEvent.DRY_SOIL
        "usb_disconnected" -> GreenhouseEvent.USB_DISCONNECTED
        else -> error("Unknown server event rule")
    }
    val (expectedMetric, domainMetric) = when (type) {
        GreenhouseEvent.OVERHEAT -> "air_temperature" to GreenhouseMetric.AIR_TEMPERATURE
        GreenhouseEvent.COLD_SOIL -> "soil_temperature" to GreenhouseMetric.SOIL_TEMPERATURE
        GreenhouseEvent.DRY_SOIL -> "soil_moisture" to GreenhouseMetric.SOIL_MOISTURE
        GreenhouseEvent.USB_DISCONNECTED -> null to null
    }
    if (type == GreenhouseEvent.USB_DISCONNECTED) {
        require(sensorId == "$expectedDevice-usb" && metric == null && unit == null && lastValue == null && threshold == null && recoveryThreshold == null)
        require(expectedDevice.startsWith("pico-"))
    } else {
        require(metric == expectedMetric && unit == if (type == GreenhouseEvent.DRY_SOIL) "percent" else "celsius")
        require(readings.any { it.sensorId == sensorId && it.metric == domainMetric })
        require(lastValue != null && threshold != null && recoveryThreshold != null)
        require(lastValue.isFinite() && threshold.isFinite() && recoveryThreshold.isFinite())
        require(if (type == GreenhouseEvent.OVERHEAT) recoveryThreshold < threshold else recoveryThreshold > threshold)
        if (unit == "percent") require(listOf(lastValue, threshold, recoveryThreshold).all { it in 0.0..100.0 })
    }
    require(activationSeconds > 0 && recoverySeconds > 0)
    fun time(value: String): Instant {
        require(value.endsWith("Z") || value.endsWith("+00:00"))
        return Instant.parse(value)
    }
    val start = time(startedAt)
    val activated = time(activatedAt)
    val last = time(lastMeasuredAt)
    val recovered = recoveredAt?.let(::time)
    require(start + activationSeconds.seconds <= activated && activated <= last && last <= generated)
    val status = when (state) {
        "active" -> ServerEventStatus.ACTIVE.also { require(recovered == null) }
        "recovered" -> ServerEventStatus.RECOVERED.also {
            require(recovered != null && recovered >= activated + recoverySeconds.seconds && recovered == last)
        }
        else -> error("Unknown server event status")
    }
    val dataQuality = when (quality) {
        "current" -> ServerEventDataQuality.CURRENT
        "unknown" -> ServerEventDataQuality.UNKNOWN
        else -> error("Unknown server event data quality")
    }
    require(status != ServerEventStatus.RECOVERED || dataQuality == ServerEventDataQuality.CURRENT)
    return ServerGreenhouseEvent(id, zoneId, deviceId, sensorId, domainMetric, unit, type, status, start, activated,
        recovered, last, lastValue, dataQuality, threshold, recoveryThreshold, activationSeconds, recoverySeconds)
}
