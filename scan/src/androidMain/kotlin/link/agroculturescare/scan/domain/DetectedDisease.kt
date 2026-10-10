package link.agroculturescare.scan.domain

data class DetectedDisease(
    val name: String,
    val confidence: Float,
    val classId: String = name,
)
