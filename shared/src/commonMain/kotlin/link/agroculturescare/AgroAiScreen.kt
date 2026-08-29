package link.agroculturescare

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Чистый UI-слой AgroAI: не знает о CameraX/ONNX/RAG. Превью камеры приходит снаружи
 * (cameraPreview) — на Android его подставляет feature-scan, на iOS сейчас это заглушка,
 * т.к. реальная камера туда ещё не портирована (см. план, Track B).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgroAiScreen(
    uiState: AgroUiState,
    onStartScan: () -> Unit,
    onReset: () -> Unit,
    cameraPreview: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("AgroAI") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (uiState is AgroUiState.Idle || uiState is AgroUiState.Scanning) {
                cameraPreview()
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                AnimatedContent(
                    targetState = uiState,
                    transitionSpec = { fadeIn() togetherWith fadeOut() }
                ) { state ->
                    when (state) {
                        is AgroUiState.Idle -> ScanButton(onClick = onStartScan)

                        is AgroUiState.Scanning -> ProgressCard(
                            message = "Анализ листа камерой...",
                            onCancel = onReset
                        )

                        is AgroUiState.ProcessingRAG -> ProgressCard(
                            message = "Обнаружено: ${state.diseaseName}\nИщу протокол лечения...",
                            onCancel = onReset
                        )

                        is AgroUiState.GeneratingAnswer -> ProgressCard(
                            message = "Формирую ответ...",
                            onCancel = onReset
                        )

                        is AgroUiState.FinalVerdict -> VerdictCard(
                            state = state,
                            onReset = onReset
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
    ) {
        Text("Сканировать", style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun ProgressCard(message: String, onCancel: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.width(24.dp))
                Text(text = message, style = MaterialTheme.typography.titleMedium)
            }
            TextButton(
                onClick = onCancel,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Отмена")
            }
        }
    }
}

@Composable
private fun VerdictCard(state: AgroUiState.FinalVerdict, onReset: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.8f),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
    ) {
        Column(
            modifier = Modifier
                .padding(20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(12.dp))

            Text(text = state.answer, style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(16.dp))

            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Источник: ${state.sources}",
                style = MaterialTheme.typography.labelMedium
            )
            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onReset,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("СБРОС / СЛЕДУЮЩИЙ КУСТ")
            }
        }
    }
}

/** Заглушка превью камеры — используется там, где реальной камеры ещё нет (iOS, Preview). */
@Composable
fun ScanPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Text("Камера недоступна", style = MaterialTheme.typography.bodyMedium)
    }
}
