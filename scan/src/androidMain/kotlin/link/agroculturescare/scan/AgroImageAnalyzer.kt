package link.agroculturescare.scan

import androidx.camera.core.ImageProxy
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import kotlinx.coroutines.runBlocking
import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.SaveObservationParams
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.mapper.toObservation
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Вызывается CameraX на executor'е, переданном в ImageAnalysis.setAnalyzer(...)
 * (см. bindCamera в ScanCameraPreview.kt — Dispatchers.IO.asExecutor()). До нажатия
 * кнопки кадры сразу закрываются. После нажатия обрабатывается один следующий кадр.
 */
class AgroImageAnalyzer(
    private val detectLeafDisease: () -> UseCase<LeafImage, LeafDetectionResult>,
    private val onUIEvent: (ScanUIEvent) -> Unit,
    private val closeDetector: () -> Unit = {},
    private val snapshotDirectory: File? = null,
    private val recordObservation: (() -> UseCase<SaveObservationParams, Observation>)? = null,
    private val modelId: () -> String = { "unknown" },
) : ScanAnalyzer {
    private val lifecycle = AnalyzerLifecycle(closeDetector)
    private val captureRequest = CaptureRequest()

    override fun requestCapture(centerYFraction: Float): Boolean = captureRequest.request(centerYFraction)

    override fun cancelCapture() {
        captureRequest.cancel()
    }

    @OptIn(ExperimentalUuidApi::class)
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
                val capturedAt = Clock.System.now()
                val id = Uuid.random().toString()
                val image = CapturedLeafImage(CameraLeafImage(imageProxy, centerYFraction))
                snapshotDirectory?.let { directory ->
                    val gatePixels = image.centerCropArgb(160)
                    val classifierPixels = image.centerCropArgb(224)
                    try {
                        saveCrop(File(directory, "scan-last-gate.png"), gatePixels, 160)
                        saveCrop(File(directory, "scan-last-classifier.png"), classifierPixels, 224)
                    } catch (error: Exception) {
                        error.rethrowIfUnrecoverable()
                        Log.w("AgroImageAnalyzer", "Не удалось сохранить debug-кадр", error)
                    }
                }
                runBlocking {
                    detectLeafDisease().execute(image)
                }
                    .fold(
                        onSuccess = { result ->
                            onUIEvent(ScanUIEvent.OnFrameAnalyzed(result))
                            recordObservation?.let { recorder ->
                                try {
                                    result.toObservation(id, capturedAt, modelId())?.let { observation ->
                                        val size = if (result is LeafDetectionResult.InputRejected) 160 else 224
                                        val params = SaveObservationParams(observation, encodeObservationThumbnail(image.centerCropArgb(size), size))
                                        runBlocking { recorder().execute(params) }.fold(
                                            onSuccess = { onUIEvent(ScanUIEvent.OnObservationSaved(it.id)) },
                                            onFailure = { it.rethrowIfUnrecoverable(); onUIEvent(ScanUIEvent.OnObservationSaveFailed) },
                                        )
                                    }
                                } catch (failure: Exception) {
                                    failure.rethrowIfUnrecoverable()
                                    onUIEvent(ScanUIEvent.OnObservationSaveFailed)
                                }
                            }
                        },
                        onFailure = { it.rethrowIfUnrecoverable(); onUIEvent(ScanUIEvent.OnAnalysisFailed(it)) }
                    )
            }
        } catch (error: Exception) {
            error.rethrowIfUnrecoverable()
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
