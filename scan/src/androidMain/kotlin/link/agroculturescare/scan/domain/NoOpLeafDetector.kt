package link.agroculturescare.scan.domain

/** Fallback, когда полный ONNX pipeline недоступен. */
object NoOpLeafDetector : LeafDetector {
    override fun detect(image: LeafImage): LeafDetectionResult = LeafDetectionResult.ModelUnavailable
}
