package link.agroculturescare.data.remote.model

import kotlinx.serialization.Serializable

@Serializable
internal data class OpenWeatherCurrentResponse(val dt: Long, val main: OpenWeatherMainResponse, val name: String? = null)
