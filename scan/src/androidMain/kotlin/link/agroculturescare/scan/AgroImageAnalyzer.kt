package link.agroculturescare.scan

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.usecase.DetectLeafDiseaseUseCase

/**
 * Вызывается CameraX на executor'е, переданном в ImageAnalysis.setAnalyzer(...)
 * (см. bindCamera в ScanCameraPreview.kt — Dispatchers.IO.asExecutor()), а не на
 * главном потоке. ImageAnalysis настроен на STRATEGY_KEEP_ONLY_LATEST — если детектор
 * не успевает за кадром, лишние кадры дропаются CameraX, а не копятся в очереди.
 * UseCase.execute() вызывается через runBlocking, а не launch, чтобы сохранить именно
 * это свойство: следующий analyze() CameraX не запустит, пока этот вызов не вернулся.
 */
class AgroImageAnalyzer(
    private val detectLeafDisease: DetectLeafDiseaseUseCase,
    private val onDetected: (DetectedDisease) -> Unit,
    private val onError: (BusinessException) -> Unit = {}
) : ImageAnalysis.Analyzer {

    override fun analyze(imageProxy: ImageProxy) {
        imageProxy.use { imageProxy ->
            runBlocking { detectLeafDisease.execute(imageProxy) }
                .onSuccess { disease -> disease?.let(onDetected) }
                .onFailure { exception -> onError(exception as BusinessException) }
        }
    }
}
