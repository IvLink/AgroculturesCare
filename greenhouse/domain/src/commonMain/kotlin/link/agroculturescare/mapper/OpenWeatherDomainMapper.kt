package link.agroculturescare.mapper

import link.agroculturescare.greenhouse.model.CurrentWeatherData
import link.agroculturescare.data.remote.model.OpenWeatherCurrentResponse
import link.agroculturescare.data.remote.model.OpenWeatherForecastResponse
import link.agroculturescare.greenhouse.model.WeatherForecast
import kotlin.time.Instant

internal fun OpenWeatherCurrentResponse.toDomain(): CurrentWeatherData {
    val humidity = requireNotNull(main.humidity)
    require(dt > 0 && main.temp.isFinite() && humidity.isFinite() && humidity in 0.0..100.0)
    return CurrentWeatherData(Instant.fromEpochSeconds(dt), main.temp, humidity, name)
}

internal fun OpenWeatherForecastResponse.toDomain(): List<WeatherForecast> {
    require(list.isNotEmpty())
    return list.map { item ->
        require(item.dt > 0 && item.main.temp.isFinite())
        item.pop?.let { require(it.isFinite() && it in 0.0..1.0) }
        WeatherForecast(Instant.fromEpochSeconds(item.dt), item.main.temp, item.pop)
    }.sortedBy { it.forecastAt }
}
