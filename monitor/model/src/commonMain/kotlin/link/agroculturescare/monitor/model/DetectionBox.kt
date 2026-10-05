package link.agroculturescare.monitor.model

import kotlinx.serialization.Serializable

/**
 * A single detected bounding box with class and confidence.
 */
@Serializable
data class DetectionBox(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val className: String,
    val confidence: Float
)
