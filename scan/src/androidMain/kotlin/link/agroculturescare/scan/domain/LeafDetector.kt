package link.agroculturescare.scan.domain

fun interface LeafDetector {
    fun detect(image: LeafImage): LeafDetectionResult
    val modelId: String get() = "unavailable"
}
