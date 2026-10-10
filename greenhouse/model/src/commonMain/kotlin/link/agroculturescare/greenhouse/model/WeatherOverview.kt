package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

data class WeatherOverview(
    val observedAt: Instant,
    val temperatureC: Double,
    val humidityPct: Double,
    val forecast: List<WeatherForecast>,
    val source: WeatherDataSource = WeatherDataSource.DEMO,
    val location: WeatherLocation? = null,
    val apiLocationName: String? = null,
    val fetchedAt: Instant = observedAt,
)
