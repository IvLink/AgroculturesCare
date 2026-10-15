package link.agroculturescare.di

import link.agroculturescare.domain.usecase.execute

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import link.agroculturescare.data.remote.OpenWeatherConfig
import link.agroculturescare.data.remote.OpenWeatherConfigProvider
import link.agroculturescare.data.remote.OpenWeatherNetworkSourceImpl
import link.agroculturescare.data.local.GreenhouseHistorySource
import link.agroculturescare.data.local.GreenhouseSnapshotSource
import link.agroculturescare.domain.DeviceLocationProvider
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.usecase.LoadWeatherUseCase
import link.agroculturescare.greenhouse.model.*
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Instant

internal class GreenhouseWeatherGraphTest {
    @Test
    fun `when app domain graph contains OpenWeather module then aggregate injects real weather not demo fallback`() = runTest {
        val now = Instant.parse("2026-10-07T12:00:00Z")
        val observed = Instant.parse("2026-10-07T11:45:00Z")
        val forecastAt = Instant.parse("2026-10-07T15:00:00Z")
        val location = WeatherLocation(12.3, 45.6, "Graph fixture")
        val storedHistory = listOf(GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, observed, 39.2))
        val historyRequests = Channel<StoreSensorHistoryParams>(Channel.UNLIMITED)
        val requests = Channel<String>(Channel.UNLIMITED)
        val client = HttpClient(MockEngine { request ->
            requests.send(request.url.encodedPath)
            respond(
                when (request.url.encodedPath) {
                    "/data/2.5/weather" -> """{"dt":${observed.epochSeconds},"main":{"temp":16.4,"humidity":72.3},"name":"Provider name"}"""
                    "/data/2.5/forecast" -> """{"list":[{"dt":${forecastAt.epochSeconds},"main":{"temp":11.2},"pop":0.35}]}"""
                    else -> error("Unexpected fixture endpoint")
                }, headers = headersOf("Content-Type", "application/json"),
            )
        })
        // Aggregate uses KoinComponent's global context; start only these domain modules.
        val application = startKoin {
            modules(greenhouseDomainModule, openWeatherModule, module {
                single<GreenhouseClockProvider> { GreenhouseClockProvider { now } }
                single<OpenWeatherConfigProvider> { OpenWeatherConfigProvider { OpenWeatherConfig("test-only-key", location) } }
                single(named<OpenWeatherNetworkSourceImpl>()) { client }
                single<DeviceLocationProvider> { DeviceLocationProvider { location } }
                // The app graph supplies disk storage. A demo-only fixture must never access it.
                single<GreenhouseSnapshotSource> { object : GreenhouseSnapshotSource {
                    override suspend fun load(key: String): GreenhouseSnapshot? = error("Demo must not read a REST cache")
                    override suspend fun store(key: String, snapshot: GreenhouseSnapshot) = error("Demo must not write a REST cache")
                } }
                single<GreenhouseHistorySource> { object : GreenhouseHistorySource {
                    override suspend fun storeAndRead(params: StoreSensorHistoryParams): List<GreenhouseSample> {
                        historyRequests.send(params)
                        return storedHistory
                    }
                } }
            })
        }
        try {
            assertSame(application.koin.get<LoadWeatherUseCase>(), application.koin.get<LoadWeatherUseCase>())
            val aggregate = application.koin.get<GreenhouseUseCases>()
            val result = aggregate.load.execute(GreenhouseScenario.NORMAL).getOrThrow()
            assertEquals(storedHistory, result.history)
            val stored = historyRequests.tryReceive().getOrThrow()
            assertEquals(MeasurementOrigin.DEMO, stored.origin)
            assertEquals(GreenhouseScenario.NORMAL, stored.scenario)
            assertEquals(4, stored.samples.size, "Only current sensor readings, not sinusoid demo history")
            assertEquals(WeatherOverview(observed, 16.4, 72.3, listOf(WeatherForecast(forecastAt, 11.2, 0.35)), WeatherDataSource.OPENWEATHER, location, "Provider name", now), result.weather)
            assertNull(result.weatherFailure)
            assertEquals(listOf(
                SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.5, now, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.AIR_HUMIDITY, 67.0, now, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 19.2, now, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.SOIL_MOISTURE, 42.0, now, SensorStatus.CURRENT),
            ), result.readings)
            val actualRequests = buildList {
                while (true) add(requests.tryReceive().getOrNull() ?: break)
            }
            assertEquals(listOf("/data/2.5/forecast", "/data/2.5/weather"), actualRequests.sorted())
        } finally { stopKoin(); client.close(); requests.close(); historyRequests.close() }
    }
}
