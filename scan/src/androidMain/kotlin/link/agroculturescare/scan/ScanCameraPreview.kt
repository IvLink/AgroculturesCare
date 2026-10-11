package link.agroculturescare.scan

import link.agroculturescare.AppStrings
import android.content.Context
import android.util.Size
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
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
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.flow.ScanStatus
import link.agroculturescare.scan.flow.ScanViewState
import link.agroculturescare.error.UIError
import link.agroculturescare.error.UIErrorFeedback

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
        PreviewView(context).apply {
            // TextureView participates in Compose drawing/visibility instead of a separate SurfaceView layer.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    DisposableEffect(lifecycleOwner, previewView, analyzer, viewState.cameraRetryKey) {
        previewView.visibility = View.VISIBLE
        val unbind = bindCamera(
            context = context,
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            analyzer = analyzer,
            onError = {
                analyzer.cancelCapture()
                currentOnUIEvent(ScanUIEvent.OnCameraFailed(it))
            }
        )
        onDispose {
            previewView.visibility = View.INVISIBLE
            analyzer.cancelCapture()
            currentOnUIEvent(ScanUIEvent.OnStopScanning)
            unbind()
        }
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { previewView }
    )
}

@Composable
fun ScanCaptureButton(
    viewState: ScanViewState,
    onCaptureRequested: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onCaptureRequested,
        enabled = viewState.status != ScanStatus.Capturing &&
            viewState.status != ScanStatus.Diagnosing && viewState.errorMessage == null,
        modifier = modifier.fillMaxWidth().height(52.dp)
    ) {
        Text(AppStrings.scanCaptureButton)
    }
}

@Composable
fun ScanFeedback(
    viewState: ScanViewState,
    onUIEvent: (ScanUIEvent) -> Unit,
    modifier: Modifier = Modifier
) {
        viewState.uiError?.let { error ->
            val retry = if (error is UIError.Blocking) ScanUIEvent.OnRetryCamera else ScanUIEvent.OnResetScan
            UIErrorFeedback(error, onRetry = { onUIEvent(retry) }, modifier = modifier,
                onDismiss = if (error is UIError.Warning) ({ onUIEvent(ScanUIEvent.OnResetScan) }) else null)
            return
        }
        val feedback = when {
            viewState.status == ScanStatus.Capturing ->
                "Анализирую кадр" to "Подождите, выполняется проверка изображения."
            viewState.status == ScanStatus.InputRejected ->
                "Наведите камеру на лист томата" to "Лист должен занимать большую часть кадра."
            viewState.status == ScanStatus.Healthy ->
                "Здоровый лист" to "Признаков поддерживаемых болезней не обнаружено."
            viewState.status == ScanStatus.Uncertain ->
                "Недостаточная уверенность" to "Попробуйте снять лист ближе и при хорошем освещении."
            viewState.status == ScanStatus.Candidate -> "Возможная болезнь" to
                (viewState.candidate?.let { candidate ->
                    "Предположение: ${candidate.name} " +
                        "(${(candidate.confidence * 100).roundToInt()}%). " +
                        "Модель может ошибаться; проверьте лист перед получением рекомендаций."
                } ?: "Результат ещё не подтверждён.")
            viewState.status == ScanStatus.Diagnosing ->
                "Открываю справочник" to "Формирую рекомендации по выбранной болезни."
            viewState.status == ScanStatus.ModelUnavailable ->
                "Модели недоступны" to "Диагностика по камере пока недоступна. Используйте ручной ввод."
            else -> null
        }
        feedback?.let { (title, message) ->
            ScanFeedback(
                title = title,
                message = message,
                onRetry = null,
                onConfirm = if (viewState.status == ScanStatus.Candidate && viewState.candidate != null) {
                    { onUIEvent(ScanUIEvent.OnConfirmCandidate) }
                } else null,
                modifier = modifier,
                historyMessage = when {
                    viewState.historySaveFailed -> AppStrings.scanHistorySaveFailed
                    viewState.savedObservationId != null -> AppStrings.scanHistorySaved
                    else -> null
                },
            )
        }
}

@Composable
private fun ScanFeedback(
    title: String,
    message: String,
    onRetry: (() -> Unit)?,
    onConfirm: (() -> Unit)?,
    modifier: Modifier = Modifier,
    historyMessage: String? = null,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
            historyMessage?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            onConfirm?.let {
                Spacer(Modifier.height(12.dp))
                Button(onClick = it, modifier = Modifier.fillMaxWidth()) {
                    Text(AppStrings.scanRecommendButton)
                }
            }
            onRetry?.let {
                Spacer(Modifier.height(12.dp))
                Button(onClick = it, modifier = Modifier.fillMaxWidth()) {
                    Text(AppStrings.modelRetry)
                }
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
            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()
            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build()
                .also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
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
        boundPreview?.setSurfaceProvider(null)
        val useCases = listOfNotNull(boundPreview, boundAnalysis).toTypedArray()
        if (useCases.isNotEmpty()) boundProvider?.unbind(*useCases)
    }
}
