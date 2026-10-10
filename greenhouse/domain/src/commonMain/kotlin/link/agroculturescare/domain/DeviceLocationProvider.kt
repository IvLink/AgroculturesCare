package link.agroculturescare.domain

import link.agroculturescare.greenhouse.model.WeatherLocation

fun interface DeviceLocationProvider {
    suspend fun current(): WeatherLocation
}
