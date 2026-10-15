package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

internal class LoadGreenhouseUseCaseTest {
    private val now = Instant.parse("2026-10-07T12:00:00Z")
    private val source = RecordingSource()
    private val resolvedFailures = mutableListOf<Throwable>()
    private val mappedFailure = BusinessException.WarningException(null, key = "mapped-greenhouse-error")
    private var clockCalls = 0
    private val useCase = LoadGreenhouseUseCase(
        GreenhouseRepository(source),
        GreenhouseClockProvider { clockCalls++; now },
        EmptyCoroutineContext,
        object : ExceptionsResolver {
            override fun resolveException(exception: Throwable): BusinessException {
                resolvedFailures += exception
                return mappedFailure
            }
        },
    )

    @Test
    fun `when any scenario is requested then exact scenario and snapshot payload are preserved`() = runTest {
        // Given distinct values in every part of the snapshot.
        val input = snapshot(listOf(reading(GreenhouseMetric.AIR_TEMPERATURE, 24.5)))
        source.snapshot = input

        // When / Then: no substitution of scenarios, values, history, or weather.
        GreenhouseScenario.entries.forEach { scenario ->
            assertEquals(input, useCase.execute(scenario).getOrThrow())
        }
        assertEquals<List<GreenhouseScenario>>(GreenhouseScenario.entries, source.requests)
        assertEquals(GreenhouseScenario.entries.size, clockCalls)
        assertEquals(emptyList(), resolvedFailures)
    }

    @Test
    fun `when reading is exactly fifteen minutes old then it is current and can raise an event`() = runTest {
        val input = snapshot(listOf(reading(GreenhouseMetric.AIR_TEMPERATURE, 30.0, now - 15.minutes)))
        source.snapshot = input
        assertEquals(input.copy(events = listOf(GreenhouseEvent.OVERHEAT)), useCase.execute(GreenhouseScenario.NORMAL).getOrThrow())
    }

    @Test
    fun `when reading is older than fifteen minutes then it is stale and cannot raise an event`() = runTest {
        val reading = reading(GreenhouseMetric.SOIL_MOISTURE, 20.0, now - 15.minutes - 1.nanoseconds)
        val input = snapshot(listOf(reading))
        source.snapshot = input
        assertEquals(input.copy(readings = listOf(reading.copy(status = SensorStatus.STALE))), useCase.execute(GreenhouseScenario.NORMAL).getOrThrow())
    }

    @Test
    fun `when current reading has no timestamp then it is stale even with a threshold value`() = runTest {
        val reading = reading(GreenhouseMetric.SOIL_TEMPERATURE, 10.0, measuredAt = null)
        val input = snapshot(listOf(reading))
        source.snapshot = input
        assertEquals(input.copy(readings = listOf(reading.copy(status = SensorStatus.STALE))), useCase.execute(GreenhouseScenario.NORMAL).getOrThrow())
    }

    @Test
    fun `when readings are already noncurrent then their status is preserved and events are suppressed`() = runTest {
        listOf(SensorStatus.STALE, SensorStatus.ERROR, SensorStatus.NOT_INSTALLED).forEach { status ->
            val input = snapshot(listOf(
                reading(GreenhouseMetric.AIR_TEMPERATURE, 35.0, status = status),
                reading(GreenhouseMetric.SOIL_TEMPERATURE, 0.0, measuredAt = null, status = status),
                reading(GreenhouseMetric.SOIL_MOISTURE, 0.0, now - 30.minutes, status),
            ))
            source.snapshot = input
            assertEquals(input, useCase.execute(GreenhouseScenario.NORMAL).getOrThrow(), status.name)
        }
    }

    @Test
    fun `when air temperature reaches thirty then only overheat event is raised`() = runTest {
        assertEvents(GreenhouseMetric.AIR_TEMPERATURE, listOf(29.99 to emptyList(), 30.0 to listOf(GreenhouseEvent.OVERHEAT), 30.01 to listOf(GreenhouseEvent.OVERHEAT)))
    }

    @Test
    fun `when soil temperature reaches ten then only cold soil event is raised`() = runTest {
        assertEvents(GreenhouseMetric.SOIL_TEMPERATURE, listOf(10.01 to emptyList(), 10.0 to listOf(GreenhouseEvent.COLD_SOIL), 9.99 to listOf(GreenhouseEvent.COLD_SOIL)))
    }

    @Test
    fun `when soil moisture reaches twenty then only dry soil event is raised`() = runTest {
        assertEvents(GreenhouseMetric.SOIL_MOISTURE, listOf(20.01 to emptyList(), 20.0 to listOf(GreenhouseEvent.DRY_SOIL), 19.99 to listOf(GreenhouseEvent.DRY_SOIL)))
    }

    @Test
    fun `when air humidity crosses other metric thresholds then no event is raised`() = runTest {
        assertEvents(GreenhouseMetric.AIR_HUMIDITY, listOf(0.0 to emptyList(), 10.0 to emptyList(), 20.0 to emptyList(), 35.0 to emptyList()))
    }

    @Test
    fun `when zero and missing values occur then zero is evaluated but null never raises an event`() = runTest {
        val input = snapshot(listOf(
            reading(GreenhouseMetric.SOIL_TEMPERATURE, 0.0),
            reading(GreenhouseMetric.SOIL_MOISTURE, 0.0),
            reading(GreenhouseMetric.AIR_TEMPERATURE, null),
            reading(GreenhouseMetric.SOIL_TEMPERATURE, null),
            reading(GreenhouseMetric.SOIL_MOISTURE, null),
        ))
        source.snapshot = input
        assertEquals(input.copy(events = listOf(GreenhouseEvent.COLD_SOIL, GreenhouseEvent.DRY_SOIL)), useCase.execute(GreenhouseScenario.NORMAL).getOrThrow())
    }

    @Test
    fun `when snapshot contains old events then they are replaced by current derived events`() = runTest {
        val input = snapshot(listOf(
            reading(GreenhouseMetric.SOIL_MOISTURE, 18.0),
            reading(GreenhouseMetric.AIR_TEMPERATURE, 35.0),
        )).copy(events = listOf(GreenhouseEvent.COLD_SOIL, GreenhouseEvent.DRY_SOIL))
        source.snapshot = input
        assertEquals(input.copy(events = listOf(GreenhouseEvent.DRY_SOIL, GreenhouseEvent.OVERHEAT)), useCase.execute(GreenhouseScenario.HOT_AND_DRY).getOrThrow())
        source.snapshot = snapshot(emptyList()).copy(events = GreenhouseEvent.entries)
        assertEquals(snapshot(emptyList()), useCase.execute(GreenhouseScenario.NORMAL).getOrThrow())
    }

    @Test
    fun `when source fails then exact mapped failure propagates without reading the clock`() = runTest {
        val failure = IllegalStateException("source unavailable")
        source.failure = failure
        assertSame(mappedFailure, useCase.execute(GreenhouseScenario.CONNECTION_ERROR).exceptionOrNull())
        assertEquals(listOf(GreenhouseScenario.CONNECTION_ERROR), source.requests)
        assertEquals(1, resolvedFailures.size)
        val resolved = assertIs<IllegalStateException>(resolvedFailures.single())
        assertEquals("source unavailable", resolved.message)
        // Coroutine stack-trace recovery may copy the exception with the original as cause.
        assertSame(failure, resolved.cause ?: resolved)
        assertEquals(0, clockCalls)
    }

    private suspend fun assertEvents(metric: GreenhouseMetric, cases: List<Pair<Double, List<GreenhouseEvent>>>) {
        cases.forEach { (value, events) ->
            val input = snapshot(listOf(reading(metric, value)))
            source.snapshot = input
            assertEquals(input.copy(events = events), useCase.execute(GreenhouseScenario.NORMAL).getOrThrow(), "$metric=$value")
        }
        assertEquals(List(cases.size) { GreenhouseScenario.NORMAL }, source.requests)
    }

    @Test
    fun `when real weather succeeds then it replaces demo weather and clears old weather failure`() = runTest {
        val input = snapshot(listOf(reading(GreenhouseMetric.AIR_TEMPERATURE, 35.0))).copy(weatherFailure = WeatherFailure.NETWORK)
        source.snapshot = input
        val real = WeatherOverview(now - 2.minutes, 17.8, 58.9, emptyList(), WeatherDataSource.OPENWEATHER, WeatherLocation(12.3, 45.6, "test location"), "API location", now)
        var calls = 0
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit): Result<WeatherOverview> { calls++; return Result.success(real) }
        }
        val loader = LoadGreenhouseUseCase(GreenhouseRepository(source), GreenhouseClockProvider { now }, EmptyCoroutineContext,
            object : ExceptionsResolver { override fun resolveException(exception: Throwable) = mappedFailure }, weather)
        assertEquals(input.copy(weather = real, weatherFailure = null, events = listOf(GreenhouseEvent.OVERHEAT)), loader.execute(GreenhouseScenario.NORMAL).getOrThrow())
        assertEquals(1, calls)
    }

    @Test
    fun `when weather fails then sensor data and events survive without demo weather fallback`() = runTest {
        val input = snapshot(listOf(reading(GreenhouseMetric.SOIL_MOISTURE, 18.0)))
        source.snapshot = input
        WeatherFailure.entries.forEach { failure ->
            val weather = object : UseCase<Unit, WeatherOverview> {
                override suspend fun execute(param: Unit) = Result.failure<WeatherOverview>(WeatherServiceException(failure))
            }
            val loader = LoadGreenhouseUseCase(GreenhouseRepository(source), GreenhouseClockProvider { now }, EmptyCoroutineContext,
                object : ExceptionsResolver { override fun resolveException(exception: Throwable) = mappedFailure }, weather)
            assertEquals(input.copy(weather = null, weatherFailure = failure, events = listOf(GreenhouseEvent.DRY_SOIL)), loader.execute(GreenhouseScenario.NORMAL).getOrThrow())
        }
    }

    @Test
    fun `when weather returns an unknown failure then partial snapshot reports network failure`() = runTest {
        val input = snapshot(emptyList())
        source.snapshot = input
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit) = Result.failure<WeatherOverview>(IllegalStateException("unexpected"))
        }
        val loader = LoadGreenhouseUseCase(GreenhouseRepository(source), GreenhouseClockProvider { now }, EmptyCoroutineContext,
            object : ExceptionsResolver { override fun resolveException(exception: Throwable) = mappedFailure }, weather)
        assertEquals(input.copy(weather = null, weatherFailure = WeatherFailure.NETWORK), loader.execute(GreenhouseScenario.NORMAL).getOrThrow())
    }

    private fun reading(metric: GreenhouseMetric, value: Double?, measuredAt: Instant? = now, status: SensorStatus = SensorStatus.CURRENT) =
        SensorReading(metric, value, measuredAt, status)

    private fun snapshot(readings: List<SensorReading>) = GreenhouseSnapshot(
        readings,
        listOf(GreenhouseSample(GreenhouseMetric.AIR_HUMIDITY, now - 30.minutes, 61.2), GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now, null)),
        WeatherOverview(now - 2.minutes, 23.7, 64.1, listOf(WeatherForecast(now + 30.minutes, 17.3, 0.42))),
        historyWindowEnd = now,
    )

    private class RecordingSource : GreenhouseSource {
        val requests = mutableListOf<GreenhouseScenario>()
        lateinit var snapshot: GreenhouseSnapshot
        var failure: Throwable? = null
        override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod): GreenhouseSnapshot {
            requests += scenario
            failure?.let { throw it }
            return snapshot
        }
    }
}
