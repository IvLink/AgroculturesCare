package link.agroculturescare.scan.domain

import androidx.camera.core.ImageProxy

/**
 * Абстракция над CV-моделью. Препроцессинг кадра (YUV -> RGB, resize под вход модели) остаётся
 * задачей конкретной реализации, а не интерфейса или анализатора.
 */
fun interface LeafDetector {
    fun detect(imageProxy: ImageProxy): DetectedDisease?
}

data class DetectedDisease(
    val name: String,
    val confidence: Float
)

/** Fallback для чистой установки, в которую ONNX-файл ещё не доставлен. */
object NoOpLeafDetector : LeafDetector {
    override fun detect(imageProxy: ImageProxy): DetectedDisease? = null
}
