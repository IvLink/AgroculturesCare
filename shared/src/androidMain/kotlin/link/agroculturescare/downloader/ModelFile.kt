package link.agroculturescare.downloader

import kotlinx.serialization.Serializable

@Serializable
data class ModelFile(
    val key: String,
    val size: Long,
    val sha256: String
)
