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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlin.math.roundToInt
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.flow.ScanViewState

private const val SHOW_DETECTION_CONFIRMATION = false

/**
 * Живое превью камеры + фоновый анализ кадров детектором.
 * Вызывающая сторона обязана убедиться, что разрешение CAMERA уже выдано —
 * этот composable его не запрашивает (permission-flow не является частью scan,
 * это ответственность экрана/Activity, вызывающей camera-фичу).
 */
@Composable
fun ScanCameraPreview(
    viewState: ScanViewState,
    analyzer: ScanAnalyzer,
    onUIEvent: (ScanUIEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val currentOnUIEvent by rememberUpdatedState(onUIEvent)

    val previewView = remember(context) {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    DisposableEffect(lifecycleOwner, previewView, analyzer) {
        val unbind = bindCamera(
            context = context,
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            analyzer = analyzer,
            onError = { currentOnUIEvent(ScanUIEvent.OnAnalysisFailed(it)) }
        )
        onDispose { unbind() }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { previewView }
        )
        if (SHOW_DETECTION_CONFIRMATION) {
            viewState.candidate?.let { detection ->
                DetectionConfirmation(
                    detection = detection,
                    onConfirm = { currentOnUIEvent(ScanUIEvent.OnConfirmDetection) },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(16.dp)
                )
            }
        }
        viewState.errorMessage?.let { message ->
            AnalysisError(
                message = message,
                onDismiss = { currentOnUIEvent(ScanUIEvent.OnDismissError) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
            )
        }
    }
}

@Composable
private fun AnalysisError(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Камера недоступна", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("ЗАКРЫТЬ")
            }
        }
    }
}

@Composable
private fun DetectionConfirmation(
    detection: DetectedDisease,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Возможный диагноз", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            Text(detection.name, style = MaterialTheme.typography.titleMedium)
            Text(
                "Уверенность ${(detection.confidence * 100).roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth()) {
                Text("ПРОВЕРИТЬ В СПРАВОЧНИКЕ")
            }
        }
    }
}

private fun bindCamera(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView,
    analyzer: ImageAnalysis.Analyzer,
    onError: (Throwable) -> Unit
): () -> Unit {
    // Listener и dispose выполняются на Main. Уход с экрана может опередить получение provider.
    var disposed = false
    var boundProvider: ProcessCameraProvider? = null
    var boundPreview: Preview? = null
    var boundAnalysis: ImageAnalysis? = null
    val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
    cameraProviderFuture.addListener({
        if (disposed) return@addListener
        try {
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

            boundProvider = cameraProvider
            boundPreview = preview
            boundAnalysis = imageAnalysis
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageAnalysis
            )
        } catch (exception: Exception) {
            onError(exception)
        }
    }, ContextCompat.getMainExecutor(context))

    return {
        disposed = true
        boundAnalysis?.clearAnalyzer()
        val useCases = listOfNotNull(boundPreview, boundAnalysis).toTypedArray()
        if (useCases.isNotEmpty()) boundProvider?.unbind(*useCases)
    }
}
