package link.agroculturescare.data.repository

import link.agroculturescare.data.remote.OpenWeatherNetworkSource

class WeatherRepository(private val source: OpenWeatherNetworkSource) {
    suspend fun current() = source.current()
    suspend fun forecast() = source.forecast()
}
