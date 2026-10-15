package link.agroculturescare.mapper

import link.agroculturescare.data.remote.SiteReadingResponse
import link.agroculturescare.data.remote.SiteSnapshotResponse
import link.agroculturescare.greenhouse.model.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal fun SiteSnapshotResponse.toDomain(expectedZone: String, now: Instant,
    period: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY): GreenhouseSnapshot {
    require(schemaVersion == 1 && origin == "simulator")
    require(historyHours == null || historyHours == period.hours)
    require(historyBucketSeconds == null || historyBucketSeconds == period.bucketSeconds)
    require(zone.id == expectedZone && zone.name.isNotBlank() && device.id.isNotBlank() && device.name.isNotBlank())
    val generated = utcInstant(generatedAt)
    require(generated <= now + 2.minutes)
    val current = readings.map { it.toReading(zone.id, device.id, generated) }.sortedBy { it.metric.ordinal }
    require(current.map { it.metric }.toSet() == GreenhouseMetric.entries.toSet() && current.size == GreenhouseMetric.entries.size)
    require(current.map { it.sensorId }.distinct().size == current.size)
    val samples = history.map { point ->
        val reading = point.toReading(zone.id, device.id, generated)
        require(reading.status == SensorStatus.CURRENT || reading.status == SensorStatus.STALE)
        GreenhouseSample(reading.metric, requireNotNull(reading.measuredAt), reading.value)
    }
    val serverEvents = events.map { it.toDomain(zone.id, device.id, generated, current) }
    require(serverEvents.map { it.id }.distinct().size == serverEvents.size)
    return GreenhouseSnapshot(current, samples, weather = null, measurementOrigin = MeasurementOrigin.SIMULATOR,
        zoneId = zone.id, zoneName = zone.name, deviceId = device.id, deviceName = device.name, serverEvents = serverEvents,
        historyPeriod = period)
}

private fun SiteReadingResponse.toReading(expectedZone: String, expectedDevice: String, generatedAt: Instant): SensorReading {
    require(zoneId == expectedZone && deviceId == expectedDevice && sensorId.isNotBlank())
    val type = when (metric) {
        "air_temperature" -> GreenhouseMetric.AIR_TEMPERATURE
        "air_humidity" -> GreenhouseMetric.AIR_HUMIDITY
        "soil_temperature" -> GreenhouseMetric.SOIL_TEMPERATURE
        "soil_moisture" -> GreenhouseMetric.SOIL_MOISTURE
        else -> error("Unknown telemetry metric")
    }
    require(unit == if (type == GreenhouseMetric.AIR_TEMPERATURE || type == GreenhouseMetric.SOIL_TEMPERATURE) "celsius" else "percent")
    require(value == null || value.isFinite())
    if (unit == "percent" && value != null) require(value in 0.0..100.0)
    val status = when (quality) {
        "current" -> SensorStatus.CURRENT
        "stale" -> SensorStatus.STALE
        "error" -> SensorStatus.ERROR
        "not_installed" -> SensorStatus.NOT_INSTALLED
        else -> error("Unknown telemetry quality")
    }
    val timestamp = measuredAt?.let(::utcInstant)
    require(timestamp == null || timestamp <= generatedAt)
    when (status) {
        SensorStatus.CURRENT, SensorStatus.STALE -> require(value != null && timestamp != null)
        SensorStatus.NOT_INSTALLED -> require(value == null && timestamp == null)
        SensorStatus.ERROR -> require(value == null)
    }
    return SensorReading(type, value, timestamp, status, sensorId, deviceId, zoneId)
}

private fun utcInstant(value: String): Instant {
    require(value.endsWith("Z") || value.endsWith("+00:00")) { "Telemetry time must be UTC" }
    return Instant.parse(value)
}
