package link.agroculturescare.data.remote.model

import kotlinx.serialization.Serializable

@Serializable
internal data class OpenWeatherForecastItemResponse(val dt: Long, val main: OpenWeatherMainResponse, val pop: Double? = null)
