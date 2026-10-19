package link.agroculturescare.mapper

import link.agroculturescare.data.remote.SiteReadingResponse
import link.agroculturescare.data.remote.SiteSnapshotResponse
import link.agroculturescare.greenhouse.model.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.math.abs
import kotlin.time.Instant

internal fun SiteSnapshotResponse.toDomain(expectedZone: String, now: Instant,
    period: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY,
    expectedOrigin: MeasurementOrigin = MeasurementOrigin.SIMULATOR, expectedBoard: String = ""): GreenhouseSnapshot {
    require(schemaVersion == 1 && expectedOrigin != MeasurementOrigin.DEMO && origin == expectedOrigin.name.lowercase())
    require(historyHours == null || historyHours == period.hours)
    require(historyBucketSeconds == null || historyBucketSeconds == period.bucketSeconds)
    require(zone.id == expectedZone && zone.name.isNotBlank() && device.id.isNotBlank() && device.name.isNotBlank())
    val generated = utcInstant(generatedAt)
    require(generated <= now + 2.minutes)
    val physical = expectedOrigin != MeasurementOrigin.SIMULATOR
    val current = readings.map { it.toReading(zone.id, device.id, generated, physical) }.sortedBy { it.metric.ordinal }
    require(current.map { it.metric }.toSet() == GreenhouseMetric.entries.toSet() && current.size == GreenhouseMetric.entries.size)
    require(current.map { it.sensorId }.distinct().size == current.size)
    val samples = history.map { point ->
        val reading = point.toReading(zone.id, device.id, generated, physical)
        require(reading.status == SensorStatus.CURRENT || reading.status == SensorStatus.STALE)
        GreenhouseSample(reading.metric, requireNotNull(reading.measuredAt), reading.value)
    }
    val serverEvents = events.map { it.toDomain(zone.id, device.id, generated, current) }
    require(serverEvents.map { it.id }.distinct().size == serverEvents.size)
    val link = if (!physical) {
        require(connection == null && lastReceivedAt == null && timestampKind == null && eventsConfigured)
        null
    } else {
        val prefix = if (expectedOrigin == MeasurementOrigin.DEVICE) "pico-" else "pico-fixture-"
        require(expectedBoard.isNotEmpty() && device.id == prefix + expectedBoard)
        require(timestampKind == "host_received_utc" && (eventsConfigured || events.isEmpty()))
        val received = lastReceivedAt?.let(::utcInstant)
        when (connection) {
            "waiting" -> {
                require(received == null && current.all { it.status == SensorStatus.WAITING } && samples.isEmpty())
                SiteConnectionStatus.WAITING
            }
            "connected", "disconnected" -> {
                require(received != null && received <= generated && current.all { it.measuredAt == received && it.status != SensorStatus.WAITING })
                if (connection == "connected") require(generated - received <= 15.seconds && received >= now - 30.seconds && received <= now + 5.seconds)
                else require(current.none { it.status == SensorStatus.CURRENT })
                if (connection == "connected") SiteConnectionStatus.CONNECTED else SiteConnectionStatus.DISCONNECTED
            }
            else -> throw IllegalArgumentException("Missing device connection state")
        }
    }
    return GreenhouseSnapshot(current, samples, weather = null, measurementOrigin = expectedOrigin,
        zoneId = zone.id, zoneName = zone.name, deviceId = device.id, deviceName = device.name, serverEvents = serverEvents,
        historyPeriod = period, connectionStatus = link, eventsConfigured = eventsConfigured,
        isPreviousMeasurement = link == SiteConnectionStatus.DISCONNECTED)
}

private fun SiteReadingResponse.toReading(expectedZone: String, expectedDevice: String, generatedAt: Instant, physical: Boolean): SensorReading {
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
        "uncalibrated" -> SensorStatus.UNCALIBRATED
        "waiting" -> SensorStatus.WAITING
        else -> error("Unknown telemetry quality")
    }
    val timestamp = measuredAt?.let(::utcInstant)
    require(timestamp == null || timestamp <= generatedAt)
    when (status) {
        SensorStatus.CURRENT, SensorStatus.STALE -> require(value != null && timestamp != null)
        SensorStatus.NOT_INSTALLED -> require(value == null && timestamp == null)
        SensorStatus.ERROR -> require(value == null)
        SensorStatus.UNCALIBRATED -> require(physical && type == GreenhouseMetric.SOIL_MOISTURE && value == null && timestamp != null && raw != null && raw in 1..65534)
        SensorStatus.WAITING -> require(physical && value == null && timestamp == null && raw == null)
    }
    require(raw == null || physical && type == GreenhouseMetric.SOIL_MOISTURE && raw in 0..65535)
    if (physical && type == GreenhouseMetric.SOIL_MOISTURE && value != null) {
        require(raw != null && raw in 1..65534 && dryRaw != null && wetRaw != null && dryRaw in 0..65535 && wetRaw in 0..65535 && abs(dryRaw-wetRaw) >= 1000)
        require(abs(value - (100.0*(raw-dryRaw)/(wetRaw-dryRaw)).coerceIn(0.0,100.0)) <= 0.011)
    } else require(dryRaw == null && wetRaw == null)
    return SensorReading(type, value, timestamp, status, sensorId, deviceId, zoneId, raw, dryRaw, wetRaw)
}

private fun utcInstant(value: String): Instant {
    require(value.endsWith("Z") || value.endsWith("+00:00")) { "Telemetry time must be UTC" }
    return Instant.parse(value)
}
