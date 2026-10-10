package link.agroculturescare.data.remote.model

import kotlinx.serialization.Serializable

@Serializable
internal data class OpenWeatherMainResponse(val temp: Double, val humidity: Double? = null)
