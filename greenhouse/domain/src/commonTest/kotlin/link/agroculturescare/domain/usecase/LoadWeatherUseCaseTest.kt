package link.agroculturescare.domain.usecase

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.remote.*
import link.agroculturescare.data.repository.WeatherRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
internal class LoadWeatherUseCaseTest {
    private var now = Instant.parse("2026-10-07T12:00:00Z")
    private var location: WeatherLocation? = WeatherLocation(12.3, 45.6, "Fixture")
    private val conditions = CurrentWeatherData(now - 12.minutes, 17.2, 63.4, "API city")
    private val forecast = listOf(WeatherForecast(now + 30.minutes, 11.3, null))
    private var currentCalls = 0
    private var forecastCalls = 0
    private var failure: WeatherFailure? = null
    private var currentGate: CompletableDeferred<Unit>? = null
    private var forecastGate: CompletableDeferred<Unit>? = null
    private val source = object : OpenWeatherNetworkSource {
        override suspend fun current(): CurrentWeatherData {
            currentCalls++; currentGate?.await()
            failure?.let { throw WeatherServiceException(it) }
            return conditions
        }
        override suspend fun forecast(): List<WeatherForecast> { forecastCalls++; forecastGate?.await(); return forecast }
    }
    private val loader = LoadWeatherUseCase(WeatherRepository(source), GreenhouseClockProvider { now }, OpenWeatherConfigProvider { OpenWeatherConfig("test-only-key", location) }, EmptyCoroutineContext, DefaultExceptionsResolver())

    @Test
    fun `when weather loads then source location fetched time and provider observed time remain distinct`() = runTest {
        assertEquals(WeatherOverview(conditions.observedAt, 17.2, 63.4, forecast, WeatherDataSource.OPENWEATHER, location, "API city", now), loader.execute(Unit).getOrThrow())
        assertEquals(1, currentCalls); assertEquals(1, forecastCalls)
    }

    @Test
    fun `when cache is younger than thirty minutes then both network requests are avoided`() = runTest {
        val first = loader.execute(Unit).getOrThrow()
        now += 30.minutes - 1.nanoseconds
        assertEquals(first, loader.execute(Unit).getOrThrow())
        assertEquals(1, currentCalls); assertEquals(1, forecastCalls)
    }

    @Test
    fun `when cache reaches thirty minutes then new weather is fetched`() = runTest {
        loader.execute(Unit).getOrThrow()
        now += 30.minutes
        assertEquals(now, loader.execute(Unit).getOrThrow().fetchedAt)
        assertEquals(2, currentCalls); assertEquals(2, forecastCalls)
    }

    @Test
    fun `when location changes then old location cache is not reused`() = runTest {
        loader.execute(Unit).getOrThrow()
        location = WeatherLocation(-23.4, 67.8, "Other fixture")
        assertEquals(location, loader.execute(Unit).getOrThrow().location)
        assertEquals(2, currentCalls); assertEquals(2, forecastCalls)
    }

    @Test
    fun `when clock moves backwards then future cache is not reused`() = runTest {
        loader.execute(Unit).getOrThrow()
        now -= 1.nanoseconds
        assertEquals(now, loader.execute(Unit).getOrThrow().fetchedAt)
        assertEquals(2, currentCalls); assertEquals(2, forecastCalls)
    }

    @Test
    fun `when two callers load simultaneously then endpoints start concurrently and one result is cached`() = runTest {
        currentGate = CompletableDeferred(); forecastGate = CompletableDeferred()
        val first = async { loader.execute(Unit).getOrThrow() }
        val second = async { loader.execute(Unit).getOrThrow() }
        runCurrent()
        assertEquals(1, currentCalls); assertEquals(1, forecastCalls)
        assertFalse(first.isCompleted); assertFalse(second.isCompleted)
        now += 1.minutes
        currentGate!!.complete(Unit); forecastGate!!.complete(Unit)
        val result = first.await()
        assertEquals(result, second.await())
        assertEquals(now, result.fetchedAt)
        assertEquals(conditions.observedAt, result.observedAt)
        assertEquals(1, currentCalls); assertEquals(1, forecastCalls)
    }

    @Test
    fun `when source fails then exact weather failure propagates and retry is not cached`() = runTest {
        failure = WeatherFailure.RATE_LIMIT
        assertEquals(WeatherFailure.RATE_LIMIT, assertIs<WeatherServiceException>(loader.execute(Unit).exceptionOrNull()).failure)
        failure = null
        assertEquals(WeatherDataSource.OPENWEATHER, loader.execute(Unit).getOrThrow().source)
        assertEquals(2, currentCalls)
    }

    @Test
    fun `when location is not configured then source is not called even if cache exists`() = runTest {
        loader.execute(Unit).getOrThrow()
        location = null
        assertEquals(WeatherFailure.NOT_CONFIGURED, assertIs<WeatherServiceException>(loader.execute(Unit).exceptionOrNull()).failure)
        assertEquals(1, currentCalls); assertEquals(1, forecastCalls)
    }
}
