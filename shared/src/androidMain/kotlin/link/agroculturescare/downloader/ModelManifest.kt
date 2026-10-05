package link.agroculturescare.downloader

import kotlinx.serialization.Serializable

@Serializable
data class ModelManifest(
    val version: Int,
    val base_url: String,
    val files: List<ModelFile>
)
