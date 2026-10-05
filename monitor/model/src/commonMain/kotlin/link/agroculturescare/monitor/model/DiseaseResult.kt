package link.agroculturescare.monitor.model

import kotlinx.serialization.Serializable

/**
 * Disease classification result attached to a detection.
 */
@Serializable
data class DiseaseResult(
    val name: String,
    val confidence: Float,
    val isHealthy: Boolean
)
