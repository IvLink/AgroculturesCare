package link.agroculturescare.domain.usecase

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.remote.OpenWeatherConfig
import link.agroculturescare.data.remote.OpenWeatherConfigProvider
import link.agroculturescare.data.remote.OpenWeatherNetworkSourceImpl
import link.agroculturescare.data.repository.WeatherRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.greenhouse.model.WeatherDataSource
import link.agroculturescare.greenhouse.model.WeatherLocation
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/** Explicit opt-in. Never emits the key, request URL, configured coordinates, or location name.
 * Live execution requires CIO in jvmTest dependencies; ordinary tests skip before config IO.
 */
internal class OpenWeatherLiveProbeTest {
    @Test
    fun liveKtorParserReturnsCurrentConditionsAndFortyForecastPoints() {
        assumeTrue("OpenWeather live probe is opt-in", System.getenv("RUN_OPENWEATHER_LIVE") in listOf("1", "true"))
        var stage = Stage.CONFIGURATION
        try {
            val configFile = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
                .map { File(it, "local.properties") }.firstOrNull { it.isFile }
                ?: error("Local configuration file is unavailable")
            val properties = Properties().apply { configFile.reader(Charsets.UTF_8).use { load(it) } }
            val key = properties.getProperty("OPENWEATHER_API_KEY").orEmpty()
            val latitude = properties.getProperty("OPENWEATHER_LATITUDE")?.toDoubleOrNull()
            val longitude = properties.getProperty("OPENWEATHER_LONGITUDE")?.toDoubleOrNull()
            val name = properties.getProperty("OPENWEATHER_LOCATION_NAME").orEmpty()
            require(key.isNotBlank() && latitude != null && longitude != null && name.isNotBlank()) { "Live configuration is incomplete" }
            val location = WeatherLocation(latitude, longitude, name)
            stage = Stage.CLIENT_SETUP
            val client = HttpClient(CIO) {
                expectSuccess = false
                install(HttpTimeout) { requestTimeoutMillis = 20_000; connectTimeoutMillis = 10_000; socketTimeoutMillis = 15_000 }
            }
            try {
                val provider = OpenWeatherConfigProvider { OpenWeatherConfig(key, location) }
                val loader = LoadWeatherUseCase(WeatherRepository(OpenWeatherNetworkSourceImpl(client, provider)), GreenhouseClockProvider { Clock.System.now() }, provider, Dispatchers.Default, DefaultExceptionsResolver())
                stage = Stage.REQUESTS
                val weather = runBlocking { withTimeout(45_000) { loader.execute(Unit).getOrThrow() } }
                val now = Clock.System.now()
                // Only UTC instants, duration, and count are emitted; never provider names,
                // configured coordinates, request URLs, keys, or raw exception messages.
                println("[openweather-live] observedAtUTC=${weather.observedAt}; observationAge=${now - weather.observedAt}; fetchedAtUTC=${weather.fetchedAt}; checkedAtUTC=$now; forecastCount=${weather.forecast.size}")
                val checks = listOf(
                    Stage.SOURCE to (weather.source == WeatherDataSource.OPENWEATHER),
                    Stage.LOCATION to (weather.location == location),
                    Stage.OBSERVATION_AGE to (weather.observedAt <= now && now - weather.observedAt < 6.hours),
                    Stage.CURRENT_FIELDS to (weather.temperatureC.isFinite() && weather.humidityPct in 0.0..100.0),
                    Stage.FORECAST_COUNT to (weather.forecast.size == 40),
                    Stage.FORECAST_ORDER to weather.forecast.zipWithNext().all { (a, b) -> a.forecastAt < b.forecastAt },
                    Stage.FORECAST_FIELDS to weather.forecast.all { it.temperatureC.isFinite() && (it.precipitationProbability == null || it.precipitationProbability!! in 0.0..1.0) },
                )
                checks.forEach { (checkStage, passed) ->
                    println("[openweather-live] stage=${checkStage.label}; status=${if (passed) "PASS" else "FAIL"}")
                }
                checks.firstOrNull { !it.second }?.let { throw ProbeAssertion(it.first) }
                println("[openweather-live] source=OPENWEATHER; observation=recent; current=valid; forecast=40; parser=valid; credentials=redacted")
            } finally { client.close() }
        } catch (failure: Throwable) {
            val diagnostic = when (failure) {
                is ProbeAssertion -> "stage=${failure.stage.label}: ${failure.stage.assertionMessage}"
                is WeatherServiceException -> "stage=${stage.label}; weatherFailure=${failure.failure.name}"
                else -> "stage=${stage.label}; operation failed; details withheld"
            }
            // Assertion text comes exclusively from the static Stage enum. Never copy
            // arbitrary Throwable.message or attach a cause containing a Ktor URL.
            throw AssertionError("OpenWeather live probe failed ($diagnostic)")
        }
    }

    private class ProbeAssertion(val stage: Stage) : AssertionError(stage.assertionMessage)

    private enum class Stage(val label: String, val assertionMessage: String) {
        CONFIGURATION("configuration", "Live configuration must be valid"),
        CLIENT_SETUP("client-setup", "CIO client must initialize"),
        REQUESTS("requests", "Weather requests must succeed"),
        SOURCE("source", "Source must be real weather"),
        LOCATION("location", "Configured location must be preserved"),
        OBSERVATION_AGE("observation-age", "Observation must be recent and not in the future (age less than six hours)"),
        CURRENT_FIELDS("current-fields", "Current fields must be valid"),
        FORECAST_COUNT("forecast-count", "Expected forty forecast points"),
        FORECAST_ORDER("order", "Forecast must be ordered"),
        FORECAST_FIELDS("fields", "Forecast fields must be valid"),
    }
}
