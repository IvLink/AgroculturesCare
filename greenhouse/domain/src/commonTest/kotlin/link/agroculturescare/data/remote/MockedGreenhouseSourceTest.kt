package link.agroculturescare.data.remote

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.greenhouse.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal class MockedGreenhouseSourceTest {
    private val now = Instant.parse("2026-10-07T12:00:00Z")
    private val source = MockedGreenhouseSource(GreenhouseClockProvider { now })

    @Test
    fun `when normal demo loads then all four readings and weather are deterministic`() = runTest {
        val snapshot = source.load(GreenhouseScenario.NORMAL)
        assertEquals(listOf(
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 24.5, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.AIR_HUMIDITY, 67.0, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 19.2, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.SOIL_MOISTURE, 42.0, now, SensorStatus.CURRENT),
        ), snapshot.readings)
        assertEquals(WeatherOverview(now, 23.0, 64.0, listOf(
            WeatherForecast(now + 3.hours, 22.0, 0.1),
            WeatherForecast(now + 6.hours, 18.0, 0.4),
            WeatherForecast(now + 9.hours, 14.0, 0.7),
        )), snapshot.weather)
        assertEquals(emptyList(), snapshot.events)
        assertEquals(100, snapshot.history.size)
        GreenhouseMetric.entries.forEach { metric ->
            val history = snapshot.history.filter { it.metric == metric }
            assertEquals((0..24).map { now - (24 - it).hours }, history.map { it.measuredAt })
            assertEquals(snapshot.readings.single { it.metric == metric }.value!!, history.first().value!!, 0.000001)
            assertEquals(snapshot.readings.single { it.metric == metric }.value!!, history.last().value!!, 0.000001)
        }
    }

    @Test
    fun `when hot and dry demo loads then only intended readings change`() = runTest {
        val snapshot = source.load(GreenhouseScenario.HOT_AND_DRY)
        assertEquals(listOf(
            SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 35.0, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.AIR_HUMIDITY, 39.0, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 26.0, now, SensorStatus.CURRENT),
            SensorReading(GreenhouseMetric.SOIL_MOISTURE, 18.0, now, SensorStatus.CURRENT),
        ), snapshot.readings)
        assertEquals(source.load(GreenhouseScenario.NORMAL).weather, snapshot.weather)
        assertEquals(emptyList(), snapshot.events, "Source supplies telemetry; domain owns event derivation")
    }

    @Test
    fun `when stale demo loads then readings and history are five hours old but weather remains current`() = runTest {
        val normal = source.load(GreenhouseScenario.NORMAL)
        val stale = source.load(GreenhouseScenario.STALE)
        assertEquals(normal.readings.map { it.copy(measuredAt = now - 5.hours) }, stale.readings)
        assertEquals(normal.history.map { it.copy(measuredAt = it.measuredAt - 5.hours) }, stale.history)
        assertEquals(normal.weather, stale.weather)
    }

    @Test
    fun `when soil moisture sensor is not installed then current and historical values are missing not zero`() = runTest {
        val normal = source.load(GreenhouseScenario.NORMAL)
        val missing = source.load(GreenhouseScenario.NOT_INSTALLED)
        assertEquals(normal.readings.take(3) + SensorReading(GreenhouseMetric.SOIL_MOISTURE, null, null, SensorStatus.NOT_INSTALLED), missing.readings)
        assertEquals(normal.history.filter { it.metric != GreenhouseMetric.SOIL_MOISTURE }, missing.history.filter { it.metric != GreenhouseMetric.SOIL_MOISTURE })
        val missingHistory = missing.history.filter { it.metric == GreenhouseMetric.SOIL_MOISTURE }
        assertEquals((0..24).map { now - (24 - it).hours }, missingHistory.map { it.measuredAt })
        missingHistory.forEach { assertNull(it.value) }
        assertEquals(normal.weather, missing.weather)
    }

    @Test
    fun `when connection error demo loads then it throws the named recoverable business failure`() = runTest {
        val failure = runCatching { source.load(GreenhouseScenario.CONNECTION_ERROR) }.exceptionOrNull()
        assertIs<BusinessException.WarningException>(failure)
        assertEquals("greenhouse_demo_connection", failure.key)
        assertNull(failure.cause)
    }
}
