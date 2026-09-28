package link.agroculturescare.scan

import androidx.camera.core.ImageProxy
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.flow.ScanUIEvent

/**
 * Вызывается CameraX на executor'е, переданном в ImageAnalysis.setAnalyzer(...)
 * (см. bindCamera в ScanCameraPreview.kt — Dispatchers.IO.asExecutor()). До нажатия
 * кнопки кадры сразу закрываются. После нажатия обрабатывается один следующий кадр.
 */
class AgroImageAnalyzer(
    private val detectLeafDisease: () -> UseCase<LeafImage, LeafDetectionResult>,
    private val onUIEvent: (ScanUIEvent) -> Unit,
    private val closeDetector: () -> Unit = {},
    private val snapshotDirectory: File? = null
) : ScanAnalyzer {
    private val lifecycle = AnalyzerLifecycle(closeDetector)
    private val captureRequest = CaptureRequest()

    override fun requestCapture(centerYFraction: Float): Boolean = captureRequest.request(centerYFraction)

    override fun cancelCapture() {
        captureRequest.cancel()
    }

    override fun analyze(imageProxy: ImageProxy) {
        val centerYFraction = captureRequest.claim()
        if (centerYFraction == null) {
            imageProxy.close()
            return
        }
        if (!lifecycle.beginAnalysis()) {
            imageProxy.close()
            return
        }
        try {
            imageProxy.use { imageProxy ->
                val cameraImage = CameraLeafImage(imageProxy, centerYFraction)
                val image = snapshotDirectory?.let { directory ->
                    val gatePixels = cameraImage.centerCropArgb(160)
                    val classifierPixels = cameraImage.centerCropArgb(224)
                    try {
                        saveCrop(File(directory, "scan-last-gate.png"), gatePixels, 160)
                        saveCrop(File(directory, "scan-last-classifier.png"), classifierPixels, 224)
                    } catch (error: Exception) {
                        Log.w("AgroImageAnalyzer", "Не удалось сохранить debug-кадр", error)
                    }
                    LeafImage { size ->
                        when (size) {
                            160 -> gatePixels
                            224 -> classifierPixels
                            else -> cameraImage.centerCropArgb(size)
                        }
                    }
                } ?: cameraImage
                runBlocking {
                    detectLeafDisease().execute(image)
                }
                    .fold(
                        onSuccess = { onUIEvent(ScanUIEvent.OnFrameAnalyzed(it)) },
                        onFailure = { onUIEvent(ScanUIEvent.OnAnalysisFailed(it)) }
                    )
            }
        } catch (error: Exception) {
            onUIEvent(ScanUIEvent.OnAnalysisFailed(error))
        } finally {
            captureRequest.finish()
            lifecycle.endAnalysis()
        }
    }

    override fun close() {
        captureRequest.close()
        lifecycle.close()
    }
}

/** PNG сохраняет ровно те пиксели, которые передаются ONNX-модели, без повторного сжатия JPEG. */
private fun saveCrop(file: File, pixels: IntArray, size: Int) {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    try {
        bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
        file.outputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
    } finally {
        bitmap.recycle()
    }
}
