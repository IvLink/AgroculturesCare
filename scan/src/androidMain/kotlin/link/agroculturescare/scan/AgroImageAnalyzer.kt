package link.agroculturescare.scan

import androidx.camera.core.ImageProxy
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.flow.ScanUIEvent

/**
 * Вызывается CameraX на executor'е, переданном в ImageAnalysis.setAnalyzer(...)
 * (см. bindCamera в ScanCameraPreview.kt — Dispatchers.IO.asExecutor()), а не на
 * главном потоке. ImageAnalysis настроен на STRATEGY_KEEP_ONLY_LATEST — если детектор
 * не успевает за кадром, лишние кадры дропаются CameraX, а не копятся в очереди.
 * UseCase.execute() вызывается через runBlocking, а не launch, чтобы сохранить именно
 * это свойство: следующий analyze() CameraX не запустит, пока этот вызов не вернулся.
 */
class AgroImageAnalyzer(
    private val detectLeafDisease: UseCase<LeafImage, DetectedDisease?>,
    private val onUIEvent: (ScanUIEvent) -> Unit,
    private val closeDetector: () -> Unit = {}
) : ScanAnalyzer {
    private val lifecycle = AnalyzerLifecycle(closeDetector)

    override fun analyze(imageProxy: ImageProxy) {
        if (!lifecycle.beginAnalysis()) {
            imageProxy.close()
            return
        }
        try {
            imageProxy.use { imageProxy ->
                runBlocking { detectLeafDisease.execute(CameraLeafImage(imageProxy)) }
                    .fold(
                        onSuccess = { onUIEvent(ScanUIEvent.OnFrameAnalyzed(it)) },
                        onFailure = { onUIEvent(ScanUIEvent.OnAnalysisFailed(it)) }
                    )
            }
        } finally {
            lifecycle.endAnalysis()
        }
    }

    override fun close() = lifecycle.close()
}
