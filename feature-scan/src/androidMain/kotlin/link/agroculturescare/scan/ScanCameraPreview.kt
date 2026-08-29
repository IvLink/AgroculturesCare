package link.agroculturescare.scan

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlin.coroutines.EmptyCoroutineContext
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafDetector
import link.agroculturescare.scan.domain.NoOpLeafDetector
import link.agroculturescare.scan.domain.exception.ScanExceptionsResolver
import link.agroculturescare.scan.domain.usecase.DetectLeafDiseaseUseCase

/**
 * Живое превью камеры + фоновый анализ кадров детектором.
 * Вызывающая сторона обязана убедиться, что разрешение CAMERA уже выдано —
 * этот composable его не запрашивает (permission-flow не является частью feature-scan,
 * это ответственность экрана/Activity, вызывающей camera-фичу).
 */
@Composable
fun ScanCameraPreview(
    modifier: Modifier = Modifier,
    detector: LeafDetector = NoOpLeafDetector,
    onDiseaseDetected: (DetectedDisease) -> Unit = {},
    onDetectionError: (BusinessException) -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val analyzer = remember(detector, onDiseaseDetected, onDetectionError) {
        val detectLeafDisease = DetectLeafDiseaseUseCase(
            detector = detector,
            context = EmptyCoroutineContext,
            resolver = ScanExceptionsResolver()
        )
        AgroImageAnalyzer(detectLeafDisease, onDiseaseDetected, onDetectionError)
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
                .also { previewView ->
                    bindCamera(ctx, lifecycleOwner, previewView, analyzer)
                }
        }
    )
}

private fun bindCamera(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView,
    analyzer: AgroImageAnalyzer
) {
    val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
    cameraProviderFuture.addListener({
        val cameraProvider = cameraProviderFuture.get()

        val preview = Preview.Builder()
            .build()
            .also {
                it.surfaceProvider = previewView.surfaceProvider
            }

        val resolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(1280, 720),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()
        val imageAnalysis = ImageAnalysis.Builder()
            .setResolutionSelector(resolutionSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        imageAnalysis.setAnalyzer(Dispatchers.IO.asExecutor(), analyzer)

        try {
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageAnalysis
            )
        } catch (exc: Exception) {
            exc.printStackTrace()
        }
    }, ContextCompat.getMainExecutor(context))
}
