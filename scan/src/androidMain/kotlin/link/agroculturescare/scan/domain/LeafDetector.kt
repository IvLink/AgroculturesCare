package link.agroculturescare.scan.domain

/**
 * Абстракция над изображением не привязывает domain-контракт к CameraX или Android Bitmap.
 * Реализация сама выбирает размер model input, а platform adapter выполняет преобразование.
 */
fun interface LeafImage {
    fun centerCropArgb(size: Int): IntArray
}

fun interface LeafDetector {
    fun detect(image: LeafImage): DetectedDisease?
}

data class DetectedDisease(
    val name: String,
    val confidence: Float
)

/** Fallback для чистой установки, в которую ONNX-файл ещё не доставлен. */
object NoOpLeafDetector : LeafDetector {
    override fun detect(image: LeafImage): DetectedDisease? = null
}
