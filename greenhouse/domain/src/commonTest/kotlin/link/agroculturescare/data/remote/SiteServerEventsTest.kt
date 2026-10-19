package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.exception.SiteTelemetryException
import link.agroculturescare.greenhouse.model.*
import link.agroculturescare.mapper.toDomain
import kotlin.test.*
import kotlin.time.Instant

internal class SiteServerEventsTest {
    private val now = Instant.parse("2026-10-12T12:00:00Z")
    private val air = SiteEventResponse("episode-air-17", "zone-1", "pc-9", "sensor-air", "air_temperature", "celsius",
        "overheat", "active", "2026-10-12T11:58:10Z", "2026-10-12T11:58:40Z", null,
        "2026-10-12T11:59:55Z", 33.75, "current", 31.75, 27.25, 30, 15)
    private val expected = ServerGreenhouseEvent("episode-air-17", "zone-1", "pc-9", "sensor-air", GreenhouseMetric.AIR_TEMPERATURE,
        "celsius", GreenhouseEvent.OVERHEAT, ServerEventStatus.ACTIVE, Instant.parse(air.startedAt),
        Instant.parse(air.activatedAt), null, Instant.parse(air.lastMeasuredAt), 33.75, ServerEventDataQuality.CURRENT,
        31.75, 27.25, 30, 15)

    private fun frame(events: List<SiteEventResponse> = emptyList()) = SiteSnapshotResponse(1, "simulator",
        SiteIdentityResponse("zone-1", "QA bed"), SiteIdentityResponse("pc-9", "QA PC"), "hot_and_dry", now.toString(),
        listOf(SiteReadingResponse("sensor-air", "pc-9", "zone-1", "air_temperature", "celsius", 35.5, now.toString(), "current"),
            SiteReadingResponse("sensor-humidity", "pc-9", "zone-1", "air_humidity", "percent", 66.25, now.toString(), "current"),
            SiteReadingResponse("sensor-soil", "pc-9", "zone-1", "soil_temperature", "celsius", 0.0, now.toString(), "current"),
            SiteReadingResponse("sensor-moisture", "pc-9", "zone-1", "soil_moisture", "percent", 0.0, now.toString(), "current")), emptyList(), events)

    @Test
    fun `when old schema one omits events then no events are inferred from hot dry readings`() = runTest {
        val body = Json.encodeToString(frame())
        assertFalse(body.contains("\"events\""))
        source(body) {
            val result = it.load(GreenhouseScenario.HOT_AND_DRY)
            assertEquals(emptyList(), result.serverEvents)
            assertEquals(emptyList(), result.events)
            assertEquals(35.5, result.readings[0].value)
            assertEquals(0.0, result.readings[3].value)
        }
    }

    @Test
    fun `when active unknown and recovered arrive then exact metadata order and boundaries survive`() = runTest {
        val cold = air.copy(id = "episode-cold-23", sensorId = "sensor-soil", metric = "soil_temperature", rule = "cold_soil",
            quality = "unknown", lastValue = 0.0, threshold = 10.5, recoveryThreshold = 12.75)
        val dry = air.copy(id = "episode-dry-41", sensorId = "sensor-moisture", metric = "soil_moisture", rule = "dry_soil",
            unit = "percent", state = "recovered", recoveredAt = "2026-10-12T11:59:20Z", lastMeasuredAt = "2026-10-12T11:59:20Z",
            lastValue = 26.5, threshold = 20.25, recoveryThreshold = 25.75)
        source(Json.encodeToString(frame(listOf(air, cold, dry)))) {
            assertEquals(listOf(expected,
                expected.copy(id = cold.id, sensorId = "sensor-soil", metric = GreenhouseMetric.SOIL_TEMPERATURE, rule = GreenhouseEvent.COLD_SOIL,
                    quality = ServerEventDataQuality.UNKNOWN, lastValue = 0.0, threshold = 10.5, recoveryThreshold = 12.75),
                expected.copy(id = dry.id, sensorId = "sensor-moisture", metric = GreenhouseMetric.SOIL_MOISTURE, unit = "percent", rule = GreenhouseEvent.DRY_SOIL,
                    state = ServerEventStatus.RECOVERED, recoveredAt = Instant.parse(dry.recoveredAt!!), lastMeasuredAt = Instant.parse(dry.lastMeasuredAt),
                    lastValue = 26.5, threshold = 20.25, recoveryThreshold = 25.75)), it.load(GreenhouseScenario.NORMAL).serverEvents)
        }
    }

    @Test
    fun `when identities rule metric or units disagree then response fails closed`() = runTest {
        listOf(air.copy(id = " "), air.copy(zoneId = "zone-2"), air.copy(deviceId = "other"), air.copy(sensorId = "unlisted"),
            air.copy(sensorId = "sensor-humidity"), air.copy(rule = "unknown"), air.copy(metric = "soil_temperature"),
            air.copy(unit = "percent")).forEach { invalid(it) }
    }

    @Test
    fun `when states quality timezone times duration or hysteresis disagree then response fails closed`() = runTest {
        listOf(air.copy(state = "pending"), air.copy(quality = "stale"), air.copy(recoveredAt = air.lastMeasuredAt),
            air.copy(state = "recovered"), air.copy(state = "recovered", recoveredAt = air.lastMeasuredAt, quality = "unknown"),
            air.copy(state = "recovered", recoveredAt = "2026-10-12T11:58:54Z", lastMeasuredAt = "2026-10-12T11:58:54Z"),
            air.copy(startedAt = "2026-10-12T11:58:11Z"), air.copy(lastMeasuredAt = "2026-10-12T11:58:39Z"),
            air.copy(lastMeasuredAt = "2026-10-12T12:00:00.000000001Z"), air.copy(startedAt = "2026-10-12T11:58:10"),
            air.copy(activatedAt = "2026-10-12T14:58:40+03:00"), air.copy(activationSeconds = 0), air.copy(recoverySeconds = -1),
            air.copy(recoveryThreshold = air.threshold), air.copy(recoveryThreshold = requireNotNull(air.threshold) + 1),
            air.copy(threshold = null), air.copy(lastValue = null), air.copy(recoveryThreshold = null)).forEach { invalid(it) }
    }

    @Test
    fun `when percentage ranges or duplicate event IDs fail then invalid response is preserved`() = runTest {
        val dry = air.copy(sensorId = "sensor-moisture", metric = "soil_moisture", unit = "percent", rule = "dry_soil", threshold = 20.0, recoveryThreshold = 25.0)
        listOf(dry.copy(lastValue = -0.001), dry.copy(lastValue = 100.001), dry.copy(threshold = -0.001),
            dry.copy(recoveryThreshold = 100.001), dry.copy(recoveryThreshold = 20.0)).forEach { invalid(it) }
        source(Json.encodeToString(frame(listOf(air, air)))) { s ->
            assertEquals(ErrorKeys.INVALID_RESPONSE, assertFailsWith<SiteTelemetryException> { s.load(GreenhouseScenario.NORMAL) }.key)
        }
        source(Json.encodeToString(frame(listOf(dry.copy(lastValue = 0.0))))) { assertEquals(0.0, it.load(GreenhouseScenario.NORMAL).serverEvents.single().lastValue) }
    }

    @Test
    fun `when event numeric evidence is nonfinite then pure mapper rejects it`() {
        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { value ->
            listOf(air.copy(lastValue = value), air.copy(threshold = value), air.copy(recoveryThreshold = value)).forEach {
                assertFailsWith<IllegalArgumentException> { frame(listOf(it)).toDomain("zone-1", now) }
            }
        }
    }

    @Test
    fun `when explicit null recovery is omitted then wire schema is invalid`() = runTest {
        val root = Json.parseToJsonElement(Json.encodeToString(frame(listOf(air)))) as JsonObject
        val event = (root.getValue("events") as JsonArray).single() as JsonObject
        val body = JsonObject(root + ("events" to JsonArray(listOf(JsonObject(event.filterKeys { it != "recovered_at" }))))).toString()
        source(body) { s -> assertEquals(ErrorKeys.INVALID_RESPONSE, assertFailsWith<SiteTelemetryException> { s.load(GreenhouseScenario.NORMAL) }.key) }
    }

    private suspend fun invalid(event: SiteEventResponse) = source(Json.encodeToString(frame(listOf(event)))) { s ->
        assertEquals(ErrorKeys.INVALID_RESPONSE, assertFailsWith<SiteTelemetryException> { s.load(GreenhouseScenario.NORMAL) }.key)
    }
    private suspend fun source(body: String, block: suspend (SiteNetworkSourceImpl) -> Unit) {
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            assertEquals("http://site.test:8080/api/v1/zones/zone-1/snapshot?hours=24", it.url.toString())
            respond(body, headers = headersOf("Content-Type", "application/json"))
        })
        try {
            block(SiteNetworkSourceImpl(client, SiteApiConfig("http://site.test:8080", "zone-1"), GreenhouseClockProvider { now }))
            assertEquals(1, calls)
        } finally { client.close() }
    }
}
