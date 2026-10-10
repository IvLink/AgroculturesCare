package link.agroculturescare.data.remote

import link.agroculturescare.greenhouse.model.WeatherLocation

/** Deliberately not a data class: default toString must not expose the API key. */
class OpenWeatherConfig(val apiKey: String, val location: WeatherLocation?)
