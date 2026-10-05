package link.agroculturescare.scan.domain

sealed interface LeafDetectionResult {
    data class InputRejected(val supportedProbability: Float) : LeafDetectionResult
    data object Healthy : LeafDetectionResult
    data object Uncertain : LeafDetectionResult
    data object ModelUnavailable : LeafDetectionResult
    data class Disease(val detection: DetectedDisease) : LeafDetectionResult
}
