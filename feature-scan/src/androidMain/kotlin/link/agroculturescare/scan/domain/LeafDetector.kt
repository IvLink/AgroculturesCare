package link.agroculturescare.scan.domain

import androidx.camera.core.ImageProxy

/**
 * Абстракция над CV-моделью (Track B: YOLO26 -> ONNX Runtime).
 * Реализация появится после того, как модель обучена и экспортирована (см. план,
 * "Первый CV MVP") — на этом шаге это только контракт для threading-каркаса анализатора,
 * поэтому препроцессинг кадра (YUV -> RGB, resize под вход модели) — задача конкретной
 * реализации, а не этого интерфейса или анализатора.
 */
fun interface LeafDetector {
    fun detect(imageProxy: ImageProxy): DetectedDisease?
}

data class DetectedDisease(
    val name: String,
    val confidence: Float
)

/** Заглушка на время, пока обученной модели ещё нет. */
object NoOpLeafDetector : LeafDetector {
    override fun detect(imageProxy: ImageProxy): DetectedDisease? = null
}
