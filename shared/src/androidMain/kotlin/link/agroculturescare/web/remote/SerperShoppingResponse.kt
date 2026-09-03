package link.agroculturescare.web.remote

import kotlinx.serialization.Serializable

@Serializable
internal data class SerperShoppingResponse(
    val shopping: List<SerperShoppingResult> = emptyList()
)

@Serializable
internal data class SerperShoppingResult(
    val title: String,
    val link: String,
    val source: String? = null,
    val price: String? = null
)
