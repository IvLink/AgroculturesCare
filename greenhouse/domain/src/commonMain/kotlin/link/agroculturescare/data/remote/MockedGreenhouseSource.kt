package link.agroculturescare.data.remote

import kotlinx.coroutines.delay
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.greenhouse.model.*
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.hours

/** Explicit simulator: does not call Pi or OpenWeather. */
class MockedGreenhouseSource(private val clockProvider: GreenhouseClockProvider) : GreenhouseSource {
    override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod): GreenhouseSnapshot {
        delay(250)
        if (scenario == GreenhouseScenario.CONNECTION_ERROR) {
            throw BusinessException.BlockingException(cause = null, key = "greenhouse_demo_connection")
        }
        val now = clockProvider.now()
        val measuredAt = if (scenario == GreenhouseScenario.STALE) now - 5.hours else now
        val hot = scenario == GreenhouseScenario.HOT_AND_DRY
        val values = listOf(
            GreenhouseMetric.AIR_TEMPERATURE to if (hot) 35.0 else 24.5,
            GreenhouseMetric.AIR_HUMIDITY to if (hot) 39.0 else 67.0,
            GreenhouseMetric.SOIL_TEMPERATURE to if (hot) 26.0 else 19.2,
            GreenhouseMetric.SOIL_MOISTURE to if (hot) 18.0 else 42.0,
        )
        val readings = values.map { (metric, value) ->
            if (scenario == GreenhouseScenario.NOT_INSTALLED && metric == GreenhouseMetric.SOIL_MOISTURE) {
                SensorReading(metric, null, null, SensorStatus.NOT_INSTALLED)
            } else {
                SensorReading(metric, value, measuredAt, SensorStatus.CURRENT)
            }
        }
        val history = readings.flatMap { reading ->
            (0..24).map { hour ->
                val amplitude = if (reading.metric == GreenhouseMetric.AIR_HUMIDITY) 5.0 else 2.0
                GreenhouseSample(
                    metric = reading.metric,
                    measuredAt = measuredAt - (24 - hour).hours,
                    value = reading.value?.let { it + sin(hour * PI / 12) * amplitude },
                )
            }
        }
        return GreenhouseSnapshot(
            readings = readings,
            history = history,
            weather = WeatherOverview(
                observedAt = now,
                temperatureC = 23.0,
                humidityPct = 64.0,
                forecast = listOf(
                    WeatherForecast(now + 3.hours, 22.0, 0.1),
                    WeatherForecast(now + 6.hours, 18.0, 0.4),
                    WeatherForecast(now + 9.hours, 14.0, 0.7),
                ),
            ),
        )
    }
}
