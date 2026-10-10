package link.agroculturescare.data.remote

import link.agroculturescare.greenhouse.model.WeatherForecast
import link.agroculturescare.greenhouse.model.CurrentWeatherData

interface OpenWeatherNetworkSource {
    suspend fun current(): CurrentWeatherData
    suspend fun forecast(): List<WeatherForecast>
}
