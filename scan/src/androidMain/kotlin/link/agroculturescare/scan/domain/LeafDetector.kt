package link.agroculturescare.scan.domain

/**
 * Абстракция над изображением не привязывает domain-контракт к CameraX или Android Bitmap.
 * Реализация сама выбирает размер model input, а platform adapter выполняет преобразование.
 */
fun interface LeafImage {
    fun centerCropArgb(size: Int): IntArray
}

fun interface LeafDetector {
    fun detect(image: LeafImage): LeafDetectionResult
}

fun interface LeafSuitabilityGate {
    fun evaluate(image: LeafImage): LeafSuitability
}

fun interface DiseaseClassifier {
    fun detect(image: LeafImage): DiseaseClassification
}

data class DetectedDisease(
    val name: String,
    val confidence: Float
)

data class LeafSuitability(
    val supported: Boolean,
    val probability: Float
)

sealed interface DiseaseClassification {
    data class Disease(val detection: DetectedDisease) : DiseaseClassification
    data object Healthy : DiseaseClassification
    data object Uncertain : DiseaseClassification
}

sealed interface LeafDetectionResult {
    data class InputRejected(val supportedProbability: Float) : LeafDetectionResult
    data object Healthy : LeafDetectionResult
    data object Uncertain : LeafDetectionResult
    data object ModelUnavailable : LeafDetectionResult
    data class Disease(val detection: DetectedDisease) : LeafDetectionResult
}

/** Fallback, когда полный ONNX pipeline недоступен. */
object NoOpLeafDetector : LeafDetector {
    override fun detect(image: LeafImage): LeafDetectionResult = LeafDetectionResult.ModelUnavailable
}
