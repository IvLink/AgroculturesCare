package link.agroculturescare.domain

import kotlinx.coroutines.flow.MutableStateFlow
import link.agroculturescare.greenhouse.model.WeatherLocation

class CurrentWeatherLocationProvider {
    private val state = MutableStateFlow<WeatherLocation?>(null)
    val current: WeatherLocation? get() = state.value
    fun update(location: WeatherLocation?) { state.value = location }
}
