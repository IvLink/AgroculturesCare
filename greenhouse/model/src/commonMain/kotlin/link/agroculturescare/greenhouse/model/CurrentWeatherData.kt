package link.agroculturescare.greenhouse.model

import kotlin.time.Instant

data class CurrentWeatherData(val observedAt: Instant, val temperatureC: Double, val humidityPct: Double, val apiLocationName: String?)
