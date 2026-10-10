package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

data class WeatherForecast(
    val forecastAt: Instant,
    val temperatureC: Double,
    val precipitationProbability: Double?,
)
