package link.agroculturescare

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview

/**
 * Точка входа UI, общая для Android и iOS. Реальный переход
 * Scanning -> ProcessingRAG -> GeneratingAnswer -> FinalVerdict
 * подключится позже: со стороны детектора (Track B) и RAG/Agent/LiteRT-LM пайплайна
 * (Track A) — на этом шаге демонстрируется только то, что state machine и layout
 * компилируются и работают на обоих таргетах.
 */
@Composable
@Preview
fun MainScreen(cameraPreview: @Composable () -> Unit = { ScanPlaceholder() }) {
    MaterialTheme {
        var uiState by remember { mutableStateOf<AgroUiState>(AgroUiState.Idle) }

        AgroAiScreen(
            uiState = uiState,
            cameraPreview = cameraPreview,
            onStartScan = { uiState = AgroUiState.Scanning },
            onReset = { uiState = AgroUiState.Idle }
        )
    }
}
