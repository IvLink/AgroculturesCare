package link.agroculturescare.web.remote

import kotlinx.serialization.Serializable

@Serializable
internal data class SerperShoppingRequest(
    val q: String,
    val gl: String? = null,
    val hl: String? = null,
    val tbs: String? = null
)
