package link.agroculturescare.monitor.model

import kotlinx.serialization.Serializable

/**
 * One detection event from the Pi monitoring system.
 */
@Serializable
data class Detection(
    val id: String,
    val timestamp: Long,
    val imageUrl: String,
    val boxes: List<DetectionBox>,
    val plantId: Int? = null
)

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

/**
 * Disease classification result attached to a detection.
 */
@Serializable
data class DiseaseResult(
    val name: String,
    val confidence: Float,
    val isHealthy: Boolean
)
