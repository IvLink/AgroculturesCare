package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.greenhouse.model.*
import kotlin.test.*
import kotlin.time.Instant

internal class OpenWeatherNetworkSourceImplTest {
    private val location = WeatherLocation(12.3, 45.6, "Fixture location")
    private val config = OpenWeatherConfigProvider { OpenWeatherConfig("test-only-key", location) }
    private val currentJson = """{"dt":1700000000,"main":{"temp":17.25,"humidity":61},"name":"API city","ignored":true}"""

    @Test
    fun `when current and forecast are requested then API25 paths and exact query parameters are used`() = runTest {
        val paths = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            assertEquals("https", request.url.protocol.name)
            assertEquals("api.openweathermap.org", request.url.host)
            assertEquals(mapOf("lat" to listOf("12.3"), "lon" to listOf("45.6"), "units" to listOf("metric"), "lang" to listOf("ru"), "appid" to listOf("test-only-key")), request.url.parameters.entries().associate { it.key to it.value })
            paths += request.url.encodedPath
            respond(if (request.url.encodedPath.endsWith("/weather")) currentJson else """{"list":[{"dt":1700003600,"main":{"temp":12.3},"pop":0.4}]}""", headers = headersOf("Content-Type", "application/json"))
        })
        try {
            val source = OpenWeatherNetworkSourceImpl(client, config)
            assertEquals(CurrentWeatherData(Instant.fromEpochSeconds(1700000000), 17.25, 61.0, "API city"), source.current())
            assertEquals(listOf(WeatherForecast(Instant.fromEpochSeconds(1700003600), 12.3, 0.4)), source.forecast())
            assertEquals(listOf("/data/2.5/weather", "/data/2.5/forecast"), paths)
        } finally { client.close() }
    }

    @Test
    fun `when forecast includes missing pop and zero pop then null and zero stay distinct and dates are sorted`() = runTest {
        withSource("""{"list":[{"dt":1700007200,"main":{"temp":9.1},"pop":0},{"dt":1700003600,"main":{"temp":12.3},"unknown":"ok"}],"city":{"ignored":true}}""") { source ->
            assertEquals(listOf(WeatherForecast(Instant.fromEpochSeconds(1700003600), 12.3, null), WeatherForecast(Instant.fromEpochSeconds(1700007200), 9.1, 0.0)), source.forecast())
        }
    }

    @Test
    fun `when provider rejects request then HTTP status maps to sanitized failure`() = runTest {
        listOf(401 to WeatherFailure.AUTHORIZATION, 403 to WeatherFailure.AUTHORIZATION, 429 to WeatherFailure.RATE_LIMIT, 500 to WeatherFailure.SERVICE, 404 to WeatherFailure.SERVICE).forEach { (code, expected) ->
            withSource("provider text containing appid=test-only-key", HttpStatusCode.fromValue(code)) { source ->
                assertSanitized(expected, runCatching { source.current() }.exceptionOrNull())
                assertSanitized(expected, runCatching { source.forecast() }.exceptionOrNull())
            }
        }
    }

    @Test
    fun `when transport throws a URL containing key then only network enum survives`() = runTest {
        val client = HttpClient(MockEngine { throw IllegalStateException("https://api.openweathermap.org/?appid=test-only-key") })
        try { assertSanitized(WeatherFailure.NETWORK, runCatching { OpenWeatherNetworkSourceImpl(client, config).current() }.exceptionOrNull()) }
        finally { client.close() }
    }

    @Test
    fun `when current JSON has invalid or missing required fields then invalid response is returned`() = runTest {
        listOf("not-json", "{}", """{"dt":0,"main":{"temp":1,"humidity":10}}""", """{"dt":1700000000,"main":{"temp":1}}""", """{"dt":1700000000,"main":{"temp":1,"humidity":101}}""", """{"dt":1700000000,"main":{"temp":"wrong","humidity":60}}""").forEach { body ->
            withSource(body) { assertSanitized(WeatherFailure.INVALID_RESPONSE, runCatching { it.current() }.exceptionOrNull()) }
        }
    }

    @Test
    fun `when forecast JSON is empty or malformed then invalid response is returned`() = runTest {
        listOf("""{"list":[]}""", """{"list":[{"dt":-1,"main":{"temp":1}}]}""", """{"list":[{"dt":1700000000,"main":{"temp":1},"pop":1.1}]}""", """{"list":[{"dt":1700000000,"main":{}}]}""").forEach { body ->
            withSource(body) { assertSanitized(WeatherFailure.INVALID_RESPONSE, runCatching { it.forecast() }.exceptionOrNull()) }
        }
    }

    @Test
    fun `when API key or location is missing then network is never called`() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine { calls++; error("must not request") })
        try {
            listOf(OpenWeatherConfig("", location), OpenWeatherConfig("test-only-key", null)).forEach { configuration ->
                val source = OpenWeatherNetworkSourceImpl(client, OpenWeatherConfigProvider { configuration })
                assertSanitized(WeatherFailure.NOT_CONFIGURED, runCatching { source.current() }.exceptionOrNull())
                assertSanitized(WeatherFailure.NOT_CONFIGURED, runCatching { source.forecast() }.exceptionOrNull())
            }
            assertEquals(0, calls)
        } finally { client.close() }
    }

    @Test
    fun `when request is cancelled then cancellation is not mapped to a weather failure`() = runTest {
        val client = HttpClient(MockEngine { throw CancellationException("test cancellation") })
        try { assertIs<CancellationException>(runCatching { OpenWeatherNetworkSourceImpl(client, config).current() }.exceptionOrNull()) }
        finally { client.close() }
    }

    private suspend fun withSource(body: String, status: HttpStatusCode = HttpStatusCode.OK, block: suspend (OpenWeatherNetworkSourceImpl) -> Unit) {
        val client = HttpClient(MockEngine { respond(body, status, headersOf("Content-Type", "application/json")) })
        try { block(OpenWeatherNetworkSourceImpl(client, config)) } finally { client.close() }
    }

    private fun assertSanitized(expected: WeatherFailure, failure: Throwable?) {
        val error = assertIs<WeatherServiceException>(failure)
        assertEquals(expected, error.failure)
        assertEquals("weather.${expected.name.lowercase()}", error.key)
        assertNull(error.cause)
        assertNull(error.message)
        assertFalse(error.toString().contains("test-only-key"))
        assertFalse(error.toString().contains("https://"))
    }
}
