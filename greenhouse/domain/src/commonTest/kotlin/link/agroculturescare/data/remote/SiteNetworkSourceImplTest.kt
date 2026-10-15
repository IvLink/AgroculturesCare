package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.exception.SiteTelemetryException
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

internal class SiteNetworkSourceImplTest {
    private val now = Instant.parse("2026-10-11T12:00:00Z")
    private val config = SiteApiConfig("http://site.test:8080/", "zone-1")

    @Test
    fun `when server returns shuffled sensor rows then canonical metric order keeps values identities and qualities attached`() = runTest {
        val rows = current()
        withSource(snapshot(readings = listOf(rows[3], rows[1], rows[0], rows[2]))) { source, _ ->
            val actual = source.load(GreenhouseScenario.NORMAL).readings
            assertEquals(listOf(
                SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.5, now, SensorStatus.CURRENT, "sensor-air", "simulator-1", "zone-1"),
                SensorReading(GreenhouseMetric.AIR_HUMIDITY, 67.0, now, SensorStatus.CURRENT, "sensor-humidity", "simulator-1", "zone-1"),
                SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 18.2, Instant.parse("2026-10-11T11:00:00Z"), SensorStatus.STALE, "sensor-soil", "simulator-1", "zone-1"),
                SensorReading(GreenhouseMetric.SOIL_MOISTURE, null, null, SensorStatus.NOT_INSTALLED, "sensor-moisture", "simulator-1", "zone-1"),
            ), actual)
        }
    }

    @Test
    fun `when site loads then exact snapshot path window IDs units origin history and zero-null distinctions survive`() = runTest {
        withSource(snapshot()) { source, requests ->
            val actual = source.load(GreenhouseScenario.HOT_AND_DRY)
            assertEquals(GreenhouseSnapshot(
                readings = listOf(
                    SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.5, now, SensorStatus.CURRENT, "sensor-air", "simulator-1", "zone-1"),
                    SensorReading(GreenhouseMetric.AIR_HUMIDITY, 67.0, now, SensorStatus.CURRENT, "sensor-humidity", "simulator-1", "zone-1"),
                    SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 18.2, Instant.parse("2026-10-11T11:00:00Z"), SensorStatus.STALE, "sensor-soil", "simulator-1", "zone-1"),
                    SensorReading(GreenhouseMetric.SOIL_MOISTURE, null, null, SensorStatus.NOT_INSTALLED, "sensor-moisture", "simulator-1", "zone-1"),
                ),
                history = listOf(
                    GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, Instant.parse("2026-10-11T11:50:00Z"), 0.0),
                    GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, Instant.parse("2026-10-11T11:55:00Z"), 23.1),
                ), weather = null, measurementOrigin = MeasurementOrigin.SIMULATOR,
                zoneId = "zone-1", zoneName = "QA zone", deviceId = "simulator-1", deviceName = "QA simulator",
            ), actual)
            val request = requests.single()
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("http://site.test:8080/api/v1/zones/zone-1/snapshot?hours=24", request.url.toString())
            assertEquals(mapOf("hours" to listOf("24")), request.url.parameters.entries().associate { it.key to it.value })
            assertNull(request.url.parameters["scenario"], "Local demo controls must never change the PC scenario")
        }
    }

    @Test
    fun `when soil moisture really is zero then current zero is not converted to missing measurement`() = runTest {
        withSource(snapshot(readings = current().dropLast(1) + reading("sensor-moisture", "soil_moisture", "percent", 0.0, now.toString(), "current"))) { source, _ ->
            assertEquals(SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, now, SensorStatus.CURRENT,
                "sensor-moisture", "simulator-1", "zone-1"), source.load(GreenhouseScenario.NORMAL).readings.last())
        }
    }

    @Test
    fun `when sensor reports error then missing value retains actual measurement timestamp and error status`() = runTest {
        val readings = current().toMutableList()
        readings[1] = reading("sensor-humidity", "air_humidity", "percent", null, now.toString(), "error")
        withSource(snapshot(readings = readings)) { source, _ ->
            assertEquals(SensorReading(GreenhouseMetric.AIR_HUMIDITY, null, now, SensorStatus.ERROR,
                "sensor-humidity", "simulator-1", "zone-1"), source.load(GreenhouseScenario.NORMAL).readings[1])
        }
    }

    @Test
    fun `when missing data snapshots regenerate metadata then repeated reads preserve old sample values times and stale quality`() = runTest {
        val old = "2026-10-11T11:50:00Z"
        val retained = current().toMutableList().also {
            it[0] = reading("sensor-air", "air_temperature", "celsius", 24.5, old, "stale")
            it[1] = reading("sensor-humidity", "air_humidity", "percent", 67.0, old, "stale")
        }
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            respond(snapshot(readings = retained, scenario = "missing_data", generatedAt =
                (if (calls == 1) now else now + 1.minutes).toString()).toString(), headers = headersOf("Content-Type", "application/json"))
        })
        try {
            val source = SiteNetworkSourceImpl(client, config, GreenhouseClockProvider { now })
            val first = source.load(GreenhouseScenario.NORMAL)
            val next = source.load(GreenhouseScenario.NORMAL)
            assertEquals(first, next, "Changing response generation time is not a new sensor measurement")
            assertEquals(Instant.parse(old), next.readings[0].measuredAt)
            assertEquals(24.5, next.readings[0].value)
            assertEquals(SensorStatus.STALE, next.readings[0].status)
            assertEquals(SensorStatus.STALE, next.readings[1].status)
            assertEquals(SensorStatus.NOT_INSTALLED, next.readings[3].status)
            assertNull(next.readings[3].measuredAt)
            assertEquals(2, calls)
        } finally { client.close() }
    }

    @Test
    fun `when API origin or schema is unsupported then it cannot be presented as simulator measurements`() = runTest {
        listOf(snapshot(origin = "device"), snapshot(origin = "demo"), snapshot(schema = 2)).forEach { payload -> assertInvalid(payload) }
    }

    @Test
    fun `when snapshot zone or reading identities mismatch then entire response fails without partial data`() = runTest {
        val badZone = current().toMutableList().also {
            it[0] = reading("sensor-air", "air_temperature", "celsius", 24.5, now.toString(), "current", zone = "zone-2")
        }
        val badDevice = current().toMutableList().also {
            it[0] = reading("sensor-air", "air_temperature", "celsius", 24.5, now.toString(), "current", device = "other-device")
        }
        listOf(snapshot(zone = "zone-2"), snapshot(readings = badZone), snapshot(readings = badDevice),
            snapshot(device = ""), snapshot(zoneName = " "), snapshot(deviceName = "")).forEach { assertInvalid(it) }
    }

    @Test
    fun `when required metric is missing duplicated or unknown then response is not a valid four-sensor frame`() = runTest {
        assertInvalid(snapshot(readings = current().dropLast(1)))
        assertInvalid(snapshot(readings = current() + current().first()))
        assertInvalid(snapshot(readings = current().dropLast(1) + reading("sensor-extra", "air_temperature", "celsius", 10.0, now.toString(), "current")))
        assertInvalid(snapshot(readings = current().dropLast(1) + reading("sensor-extra", "unsupported", "percent", 10.0, now.toString(), "current")))
    }

    @Test
    fun `when distinct metrics reuse sensor identity then duplicate IDs are rejected`() = runTest {
        val readings = current().toMutableList()
        readings[1] = reading("sensor-air", "air_humidity", "percent", 67.0, now.toString(), "current")
        assertInvalid(snapshot(readings = readings))
    }

    @Test
    fun `when units or percent ranges contradict metric then response is invalid not silently converted`() = runTest {
        listOf(
            reading("sensor-air", "air_temperature", "percent", 24.5, now.toString(), "current"),
            reading("sensor-air", "air_temperature", "fahrenheit", 75.0, now.toString(), "current"),
        ).forEach { row -> assertInvalid(snapshot(readings = listOf(row) + current().drop(1))) }
        listOf(-0.1, 100.1).forEach { value ->
            val readings = current().toMutableList().also {
                it[1] = reading("sensor-humidity", "air_humidity", "percent", value, now.toString(), "current")
            }
            assertInvalid(snapshot(readings = readings))
        }
    }

    @Test
    fun `when generation is more than two minutes in future then reject but exact tolerance is accepted`() = runTest {
        withSource(snapshot(generatedAt = (now + 2.minutes).toString())) { source, _ ->
            assertEquals(MeasurementOrigin.SIMULATOR, source.load(GreenhouseScenario.NORMAL).measurementOrigin)
        }
        assertInvalid(snapshot(generatedAt = (now + 2.minutes + 1.milliseconds).toString()))
        val readings = current().toMutableList().also {
            it[0] = reading("sensor-air", "air_temperature", "celsius", 24.5, (now + 1.milliseconds).toString(), "current")
        }
        assertInvalid(snapshot(readings = readings))
    }

    @Test
    fun `when times are not UTC or not parseable then reject misleading timestamps`() = runTest {
        listOf("2026-10-11T14:00:00+02:00", "2026-10-11T12:00:00", "not-a-time").forEach { timestamp ->
            assertInvalid(snapshot(generatedAt = timestamp))
            val readings = current().toMutableList().also {
                it[0] = reading("sensor-air", "air_temperature", "celsius", 24.5, timestamp, "current")
            }
            assertInvalid(snapshot(readings = readings))
        }
        withSource(snapshot(generatedAt = "2026-10-11T12:00:00+00:00")) { source, _ ->
            assertEquals(now, source.load(GreenhouseScenario.NORMAL).readings.first().measuredAt)
        }
    }

    @Test
    fun `when quality value and timestamp disagree then response is invalid instead of manufacturing freshness`() = runTest {
        listOf(
            reading("sensor-air", "air_temperature", "celsius", null, now.toString(), "current"),
            reading("sensor-air", "air_temperature", "celsius", 24.5, null, "stale"),
            reading("sensor-air", "air_temperature", "celsius", 24.5, now.toString(), "error"),
            reading("sensor-air", "air_temperature", "celsius", null, now.toString(), "not_installed"),
            reading("sensor-air", "air_temperature", "celsius", 24.5, now.toString(), "unknown-quality"),
        ).forEach { row -> assertInvalid(snapshot(readings = listOf(row) + current().drop(1))) }
    }

    @Test
    fun `when history has wrong IDs unit future time or errored quality then response fails as a whole`() = runTest {
        listOf(
            reading("history-air", "air_temperature", "celsius", 23.0, now.toString(), "current", zone = "zone-2"),
            reading("history-air", "air_temperature", "percent", 23.0, now.toString(), "current"),
            reading("history-air", "air_temperature", "celsius", 23.0, (now + 1.milliseconds).toString(), "current"),
            reading("history-air", "air_temperature", "celsius", null, now.toString(), "error"),
        ).forEach { row -> assertInvalid(snapshot(history = listOf(row))) }
        withSource(snapshot(history = emptyList())) { source, _ ->
            assertEquals(emptyList(), source.load(GreenhouseScenario.NORMAL).history, "No actual history is valid; do not backfill")
        }
    }

    @Test
    fun `when JSON is malformed or required payload is missing then no demo or partial frame is returned`() = runTest {
        listOf("not-json", "{}", snapshot().toString().replace("\"readings\":", "\"wrong_readings\":"),
            snapshot().toString().replace("\"history\":", "\"wrong_history\":")).forEach { assertInvalid(it) }
    }

    @Test
    fun `when telemetry service returns failure then status classification takes priority over decoding`() = runTest {
        listOf(503 to ErrorKeys.SERVICE, 500 to ErrorKeys.SERVICE, 404 to ErrorKeys.REQUEST_REJECTED).forEach { (code, key) ->
            withSource("private server details", status = code) { source, requests ->
                val failure = assertFailsWith<SiteTelemetryException> { source.load(GreenhouseScenario.NORMAL) }
                assertEquals(key, failure.key)
                assertEquals(code.toString(), failure.id)
                assertNull(failure.cause)
                assertSanitized(failure)
                assertEquals(1, requests.size)
            }
        }
    }

    @Test
    fun `when connection fails then blocking connection error retains diagnostics only in cause`() = runTest {
        val original = IOException("http://site.test:8080/private?credential=qa-secret")
        withSource(snapshot(), transport = { original }) { source, _ ->
            val failure = assertFailsWith<SiteTelemetryException> { source.load(GreenhouseScenario.NORMAL) }
            assertEquals(ErrorKeys.CONNECTION, failure.key)
            assertSanitized(failure)
            assertOrigin(original, assertNotNull(failure.cause))
        }
    }

    @Test
    fun `when HTTP request times out then blocking timeout does not become invalid response or connection`() = runTest {
        withSource(snapshot(), transport = { HttpRequestTimeoutException(it) }) { source, _ ->
            val failure = assertFailsWith<SiteTelemetryException> { source.load(GreenhouseScenario.NORMAL) }
            assertEquals(ErrorKeys.TIMEOUT, failure.key)
            assertSanitized(failure)
            assertIs<HttpRequestTimeoutException>(failure.cause)
        }
    }

    @Test
    fun `when request is cancelled then original cancellation propagates instead of a telemetry failure`() = runTest {
        val original = CancellationException("site load cancelled")
        withSource(snapshot(), transport = { original }) { source, _ ->
            assertOrigin(original, assertFailsWith<CancellationException> { source.load(GreenhouseScenario.NORMAL) })
        }
    }

    @Test
    fun `when request has fatal error then original escapes instead of a telemetry failure`() = runTest {
        val original = AssertionError("site transport invariant")
        withSource(snapshot(), transport = { original }) { source, _ ->
            assertOrigin(original, assertFailsWith<Error> { source.load(GreenhouseScenario.NORMAL) })
        }
    }

    @Test
    fun `when source configuration has nonHTTP URL or path injecting zone then reject before any request`() {
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(MockEngine { request -> requests += request; error("Configuration must fail before transport") })
        try {
            listOf(SiteApiConfig("file:///private", "zone-1"), SiteApiConfig("http://site.test", "zone-1/other"),
                SiteApiConfig("http://site.test", " ")).forEach { invalid ->
                assertFailsWith<IllegalArgumentException> { SiteNetworkSourceImpl(client, invalid, GreenhouseClockProvider { now }) }
            }
            assertEquals(emptyList(), requests)
        } finally { client.close() }
    }

    private suspend fun assertInvalid(payload: JsonObject) = assertInvalid(payload.toString())
    private suspend fun assertInvalid(payload: String) {
        withSource(payload) { source, requests ->
            val failure = assertFailsWith<SiteTelemetryException> { source.load(GreenhouseScenario.NORMAL) }
            assertEquals(ErrorKeys.INVALID_RESPONSE, failure.key)
            assertNull(failure.id)
            assertNotNull(failure.cause)
            assertSanitized(failure)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `when week selected then exact 168 hour request and matching metadata select weekly response`() = runTest {
        val payload = JsonObject(snapshot() + mapOf("history_hours" to JsonPrimitive(168), "history_bucket_seconds" to JsonPrimitive(1800)))
        withSource(payload) { source, requests ->
            assertEquals(GreenhouseHistoryPeriod.WEEK, source.load(GreenhouseScenario.NORMAL, GreenhouseHistoryPeriod.WEEK).historyPeriod)
            assertEquals("http://site.test:8080/api/v1/zones/zone-1/snapshot?hours=168", requests.single().url.toString())
            assertEquals(HttpMethod.Get, requests.single().method)
        }
    }
    @Test
    fun `when response metadata contradicts requested week then reject rather than mislabel a day`() = runTest {
        for (metadata in listOf(mapOf("history_hours" to JsonPrimitive(24)), mapOf("history_bucket_seconds" to JsonPrimitive(300)))) {
            withSource(JsonObject(snapshot() + metadata)) { source, _ ->
                val failure = assertFailsWith<SiteTelemetryException> { source.load(GreenhouseScenario.NORMAL, GreenhouseHistoryPeriod.WEEK) }
                assertEquals(ErrorKeys.INVALID_RESPONSE, failure.key)
            }
        }
    }
    private suspend fun withSource(payload: JsonObject, status: Int = 200, transport: ((HttpRequestData) -> Throwable)? = null,
        block: suspend (SiteNetworkSourceImpl, List<HttpRequestData>) -> Unit) = withSource(payload.toString(), status, transport, block)

    private suspend fun withSource(payload: String, status: Int = 200, transport: ((HttpRequestData) -> Throwable)? = null,
        block: suspend (SiteNetworkSourceImpl, List<HttpRequestData>) -> Unit) {
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(MockEngine { request ->
            requests += request
            transport?.let { throw it(request) }
            respond(payload, HttpStatusCode.fromValue(status), headersOf("Content-Type", "application/json"))
        }) { expectSuccess = true }
        try { block(SiteNetworkSourceImpl(client, config, GreenhouseClockProvider { now }), requests) }
        finally { client.close() }
    }

    private fun current(): List<JsonObject> = listOf(
        reading("sensor-air", "air_temperature", "celsius", 24.5, now.toString(), "current"),
        reading("sensor-humidity", "air_humidity", "percent", 67.0, now.toString(), "current"),
        reading("sensor-soil", "soil_temperature", "celsius", 18.2, "2026-10-11T11:00:00Z", "stale"),
        reading("sensor-moisture", "soil_moisture", "percent", null, null, "not_installed"),
    )

    private fun snapshot(readings: List<JsonObject> = current(), history: List<JsonObject> = listOf(
        reading("sensor-moisture", "soil_moisture", "percent", 0.0, "2026-10-11T11:50:00Z", "stale"),
        reading("sensor-air", "air_temperature", "celsius", 23.1, "2026-10-11T11:55:00Z", "current"),
    ), origin: String = "simulator", schema: Int = 1, zone: String = "zone-1", zoneName: String = "QA zone",
        device: String = "simulator-1", deviceName: String = "QA simulator", generatedAt: String = now.toString(), scenario: String = "normal") = buildJsonObject {
        put("schema_version", schema); put("origin", origin); put("scenario", scenario); put("generated_at", generatedAt)
        put("zone", buildJsonObject { put("id", zone); put("name", zoneName) })
        put("device", buildJsonObject { put("id", device); put("name", deviceName) })
        put("readings", JsonArray(readings)); put("history", JsonArray(history)); put("ignored_future_field", "safe")
    }

    private fun reading(sensor: String, metric: String, unit: String, value: Double?, time: String?, quality: String,
        zone: String = "zone-1", device: String = "simulator-1") = buildJsonObject {
        put("sensor_id", sensor); put("device_id", device); put("zone_id", zone); put("metric", metric); put("unit", unit)
        put("value", value?.let(::JsonPrimitive) ?: JsonNull); put("measured_at", time?.let(::JsonPrimitive) ?: JsonNull)
        put("quality", quality)
    }

    private fun assertSanitized(failure: SiteTelemetryException) {
        assertIs<BusinessException.BlockingException>(failure)
        assertNull(failure.message)
        assertFalse(failure.toString().contains("qa-secret"))
        assertFalse(failure.toString().contains("http://"))
    }

    private fun assertOrigin(expected: Throwable, actual: Throwable) {
        assertEquals(expected::class, actual::class)
        assertEquals(expected.message, actual.message)
        var current = actual
        val visited = mutableSetOf<Throwable>()
        while (current !== expected && current.cause != null && visited.add(current)) current = current.cause!!
        assertSame(expected, current)
    }
}
