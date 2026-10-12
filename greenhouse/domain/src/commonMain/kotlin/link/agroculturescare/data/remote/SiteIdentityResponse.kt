package link.agroculturescare.data.remote

import kotlinx.serialization.Serializable

@Serializable
internal data class SiteIdentityResponse(val id: String, val name: String)
