package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.data.local.GreenhouseHistorySource
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.repository.GreenhouseHistoryRepository
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

internal class LoadGreenhouseHistoryTest {
    private val now = Instant.parse("2026-10-09T12:00:00Z")
    private val since = now - 168.hours
    private var input = GreenhouseSnapshot(emptyList(), emptyList(), null, historyWindowEnd = now)
    private val requests = mutableListOf<StoreSensorHistoryParams>()
    private val durable = listOf(GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now - 2.hours, 38.7))
    private var historyFailure: Throwable? = null
    private val history = GreenhouseHistoryRepository(object : GreenhouseHistorySource {
        override suspend fun storeAndRead(params: StoreSensorHistoryParams): List<GreenhouseSample> {
            requests += params
            historyFailure?.let { throw it }
            return durable
        }
    })
    private val repository = GreenhouseRepository(object : GreenhouseSource {
        override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod) = input
    })
    private fun loader(weather: UseCase<Unit, WeatherOverview>? = null) = LoadGreenhouseUseCase(repository, GreenhouseClockProvider { now }, EmptyCoroutineContext, DefaultExceptionsResolver(), weather, history)

    @Test
    fun `when simulator loads then incoming actual history and current zero are stored under simulator origin with metadata intact`() = runTest {
        val boundary = GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, since, 17.2)
        val prior = GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now - 1.hours, 0.0)
        val current = SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, now, SensorStatus.CURRENT,
            "sensor-soil", "simulator-1", "zone-1")
        val stale = SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.0, now - 16.minutes, SensorStatus.CURRENT,
            "sensor-air", "simulator-1", "zone-1")
        input = input.copy(measurementOrigin = MeasurementOrigin.SIMULATOR, zoneId = "zone-1", zoneName = "QA bed",
            deviceId = "simulator-1", deviceName = "QA PC", readings = listOf(current, stale),
            history = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, since - 1.nanoseconds, 99.0), boundary, prior,
                GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now + 1.nanoseconds, 88.0)))

        val result = loader().execute(GreenhouseScenario.NORMAL).getOrThrow()

        assertEquals(listOf(StoreSensorHistoryParams(MeasurementOrigin.SIMULATOR, GreenhouseScenario.NORMAL,
            listOf(boundary, prior, GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now, 0.0)), since, now)), requests)
        assertEquals(input.copy(readings = listOf(current, stale.copy(status = SensorStatus.STALE)), history = durable,
            events = emptyList()), result)
        assertEquals(emptyList(), result.events, "Remote values must not create immediate client events before server confirmation")
    }

    @Test
    fun `when simulator loads without app history storage then remote actual history is preserved without replacement`() = runTest {
        val remoteHistory = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now - 1.hours, 17.2))
        input = input.copy(measurementOrigin = MeasurementOrigin.SIMULATOR, history = remoteHistory,
            zoneId = "zone-1", zoneName = "QA bed", deviceId = "simulator-1", deviceName = "QA PC")
        val useCase = LoadGreenhouseUseCase(repository, GreenhouseClockProvider { now }, EmptyCoroutineContext, DefaultExceptionsResolver())
        assertEquals(input, useCase.execute(GreenhouseScenario.NORMAL).getOrThrow())
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `when demo loads then generated history is ignored and only current nonmissing readings are stored`() = runTest {
        input = input.copy(readings = listOf(
            SensorReading(GreenhouseMetric.SOIL_MOISTURE, 0.0, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.AIR_HUMIDITY, null, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 31.0, now - 16.minutes, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 18.0, now, SensorStatus.ERROR),
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 20.0, null, SensorStatus.CURRENT),
        ), history = listOf(GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now - 1.hours, 99.9)))
        val result = loader().execute(GreenhouseScenario.HOT_AND_DRY).getOrThrow()
        assertEquals(listOf(StoreSensorHistoryParams(MeasurementOrigin.DEMO, GreenhouseScenario.HOT_AND_DRY,
            listOf(GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, now, 0.0)), since, now)), requests)
        assertEquals(durable, result.history)
        assertEquals(listOf(GreenhouseEvent.DRY_SOIL), result.events)
    }

    @Test
    fun `when device history loads then seven day retention preserves null zero and excludes older or future points`() = runTest {
        val lower = GreenhouseSample(GreenhouseMetric.SOIL_MOISTURE, since, null)
        val upper = GreenhouseSample(GreenhouseMetric.AIR_HUMIDITY, now, 0.0)
        input = input.copy(measurementOrigin = MeasurementOrigin.DEVICE,
            readings = listOf(SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 21.3, now, SensorStatus.CURRENT)),
            history = listOf(GreenhouseSample(GreenhouseMetric.AIR_HUMIDITY, since - 1.nanoseconds, 44.0), lower, upper,
                GreenhouseSample(GreenhouseMetric.AIR_HUMIDITY, now + 1.nanoseconds, 55.0)))
        assertEquals(durable, loader().execute(GreenhouseScenario.NORMAL).getOrThrow().history)
        assertEquals(StoreSensorHistoryParams(MeasurementOrigin.DEVICE, GreenhouseScenario.NORMAL,
            listOf(lower, upper, GreenhouseSample(GreenhouseMetric.AIR_TEMPERATURE, now, 21.3)), since, now), requests.single())
    }

    @Test
    fun `when demo scenario changes then storage receives exact scenario and origin each time`() = runTest {
        val useCase = loader()
        GreenhouseScenario.entries.forEach { useCase.execute(it).getOrThrow() }
        assertEquals(GreenhouseScenario.entries.toList(), requests.map { it.scenario })
        assertTrue(requests.all { it.origin == MeasurementOrigin.DEMO && it.samples.isEmpty() && it.since == since && it.until == now })
    }

    @Test
    fun `when database fails then mapped failure propagates instead of pretending history is empty`() = runTest {
        historyFailure = IllegalStateException("fixture database failure")
        val failure = assertIs<BusinessException.WarningException>(loader().execute(GreenhouseScenario.NORMAL).exceptionOrNull())
        assertEquals("fixture database failure", failure.message)
        assertIs<IllegalStateException>(failure.cause)
        assertEquals(1, requests.size)
    }

    @Test
    fun `when weather has no configured location then sensor readings and durable history remain available`() = runTest {
        val reading = SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.1, now, SensorStatus.CURRENT)
        input = input.copy(readings = listOf(reading))
        val weather = object : UseCase<Unit, WeatherOverview> {
            override suspend fun execute(param: Unit) = Result.failure<WeatherOverview>(WeatherServiceException(WeatherFailure.NOT_CONFIGURED))
        }
        assertEquals(input.copy(history = durable, weatherFailure = WeatherFailure.NOT_CONFIGURED), loader(weather).execute(GreenhouseScenario.NORMAL).getOrThrow())
        assertEquals(listOf(GreenhouseSample(reading.metric, now, 24.1)), requests.single().samples)
    }
}
