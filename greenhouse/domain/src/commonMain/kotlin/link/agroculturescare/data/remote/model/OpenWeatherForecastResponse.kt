package link.agroculturescare.data.remote.model

import kotlinx.serialization.Serializable

@Serializable
internal data class OpenWeatherForecastResponse(val list: List<OpenWeatherForecastItemResponse>)
