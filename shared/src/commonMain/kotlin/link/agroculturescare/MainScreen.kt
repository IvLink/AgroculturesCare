package link.agroculturescare

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

/**
 * Точка входа UI, общая для Android и iOS.
 *
 * Состояние сюда приходит снаружи, а не заводится внутри: на Android его держит AgroViewModel
 * (androidMain), потому что за ним стоят Koog и LiteRT-LM, а их в commonMain нет и не будет —
 * LiteRT-LM под iOS доступен через Swift и всё ещё Early Preview (см. план). Поэтому iOS-таргет
 * остаётся тем же, чем был: экраном без агента.
 */
@Composable
fun MainScreen(
    uiState: AgroUiState,
    onAsk: (String) -> Unit,
    onCancel: () -> Unit,
    onReset: () -> Unit,
    cameraPreview: @Composable () -> Unit = { ScanPlaceholder() }
) {
    MaterialTheme {
        AgroAiScreen(
            uiState = uiState,
            onAsk = onAsk,
            onCancel = onCancel,
            onReset = onReset,
            cameraPreview = cameraPreview
        )
    }
}

@Composable
@Preview
private fun MainScreenPreview() {
    MainScreen(
        uiState = AgroUiState.Idle,
        onAsk = {},
        onCancel = {},
        onReset = {}
    )
}
