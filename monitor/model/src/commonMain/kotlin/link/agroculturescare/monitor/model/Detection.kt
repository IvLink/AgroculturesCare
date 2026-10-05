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
