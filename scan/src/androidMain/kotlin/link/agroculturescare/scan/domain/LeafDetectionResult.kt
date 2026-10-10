package link.agroculturescare.scan.domain

sealed interface LeafDetectionResult {
    data class InputRejected(val supportedProbability: Float) : LeafDetectionResult
    data class Healthy(val confidence: Float? = null) : LeafDetectionResult
    data class Uncertain(val confidence: Float? = null) : LeafDetectionResult
    data object ModelUnavailable : LeafDetectionResult
    data class Disease(val detection: DetectedDisease) : LeafDetectionResult
}
