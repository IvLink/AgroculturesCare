package link.agroculturescare.downloader

import link.agroculturescare.AppStrings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private fun friendlyName(key: String): String = when {
    key.contains("gemma", ignoreCase = true) -> "LLM модель (Gemma)"
    key.contains("model_quantized", ignoreCase = true) -> "Модель векторизации (E5)"
    key.contains("tokenizer", ignoreCase = true) -> "Токенизатор"
    key.contains("gate", ignoreCase = true) -> "Классификатор листа (gate)"
    key.contains("phone_pilot", ignoreCase = true) -> "Классификатор болезней (pilot)"
    key.contains("yolo", ignoreCase = true) -> "Классификатор болезней"
    else -> key.substringAfterLast('/')
}

/** Shows model download progress. When complete, calls [onComplete] to proceed to the main app. */
@Composable
fun ModelDownloadScreen(
    manager: ModelDownloadManager,
    manifestUrl: String,
    onComplete: () -> Unit
) {
    val state by manager.state.collectAsState()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFFE8F3D8), Color(0xFFF6FAEF))))
            .safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ModelPreparationIllustration(state is ModelDownloadState.CheckingManifest ||
            state is ModelDownloadState.Downloading || state is ModelDownloadState.Verifying)
        Spacer(Modifier.height(24.dp))
        Text(
            text = AppStrings.appName,
            style = MaterialTheme.typography.headlineLarge
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = AppStrings.modelPrepTitle,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(32.dp))

        when (state) {
            is ModelDownloadState.Idle -> {
                Text(AppStrings.modelDownloadHint, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { scope.launch { manager.downloadMissing(manifestUrl) } }) {
                    Text(AppStrings.modelDownloadButton)
                }
            }

            is ModelDownloadState.CheckingManifest -> {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(AppStrings.modelChecking, style = MaterialTheme.typography.bodyLarge)
            }

            is ModelDownloadState.Downloading -> {
                val s = state as ModelDownloadState.Downloading
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(friendlyName(s.fileName), style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { s.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${s.downloaded / 1024 / 1024} / ${s.total / 1024 / 1024} МБ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is ModelDownloadState.Verifying -> {
                val s = state as ModelDownloadState.Verifying
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text(AppStrings.modelVerifying(friendlyName(s.fileName)), style = MaterialTheme.typography.bodyLarge)
            }

            is ModelDownloadState.Error -> {
                val s = state as ModelDownloadState.Error
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(AppStrings.modelError, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        Text(s.message, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(onClick = { scope.launch { manager.downloadMissing(manifestUrl) } }) {
                    Text(AppStrings.modelRetry)
                }
            }

            is ModelDownloadState.Complete -> {
                Text(AppStrings.modelReady, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onComplete) {
                    Text(AppStrings.modelContinue)
                }
            }
        }
    }
}

@Composable
private fun ModelPreparationIllustration(animated: Boolean) {
    val sway = if (animated) {
        val transition = rememberInfiniteTransition(label = "model-preparation-sprout")
        transition.animateFloat(
            initialValue = -4f,
            targetValue = 4f,
            animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
            label = "sprout-sway",
        )
    } else null
    Canvas(Modifier.size(144.dp)) {
        val unit = size.minDimension / 100f
        drawCircle(Color.White.copy(alpha = 0.72f))
        drawCircle(Color(0xFFE6BC5C), 9 * unit, Offset(74 * unit, 27 * unit))
        rotate(sway?.value ?: 0f, Offset(50 * unit, 78 * unit)) {
            drawLine(Color(0xFF50753B), Offset(50 * unit, 78 * unit), Offset(50 * unit, 44 * unit),
                strokeWidth = 3 * unit, cap = StrokeCap.Round)
            val leftLeaf = Path().apply {
                moveTo(50 * unit, 59 * unit)
                cubicTo(29 * unit, 62 * unit, 24 * unit, 43 * unit, 27 * unit, 36 * unit)
                cubicTo(46 * unit, 36 * unit, 53 * unit, 47 * unit, 50 * unit, 59 * unit)
                close()
            }
            val rightLeaf = Path().apply {
                moveTo(50 * unit, 48 * unit)
                cubicTo(47 * unit, 33 * unit, 62 * unit, 28 * unit, 73 * unit, 32 * unit)
                cubicTo(73 * unit, 46 * unit, 61 * unit, 53 * unit, 50 * unit, 48 * unit)
                close()
            }
            drawPath(leftLeaf, Color(0xFF709C4E))
            drawPath(rightLeaf, Color(0xFF50753B))
        }
        drawLine(Color(0xFFAD8C67), Offset(29 * unit, 79 * unit), Offset(71 * unit, 79 * unit),
            strokeWidth = 4 * unit, cap = StrokeCap.Round)
    }
}
