package link.agroculturescare

import androidx.compose.ui.window.ComposeUIViewController

/*
 * Заглушки вместо обратных вызовов — не забытая работа, а состояние дел: агент (Koog + LiteRT-LM)
 * живёт в androidMain, под iOS LiteRT-LM доступен только из Swift и всё ещё Early Preview. Экран
 * на iOS показывает, что multiplatform-часть собирается и работает, — ровно та роль, которая за
 * ним и записана в плане.
 */
fun MainViewController() = ComposeUIViewController {
    MainScreen(
        diagnosis = DiagnosisUiState(busy = null),
        onDiagnose = {},
        onFindProducts = {},
        onShowDoseForm = {},
        onCalculate = { _, _, _, _ -> },
        onResetDiagnosis = {},
        agent = AgentUiState.Idle,
        onAsk = {},
        onCancelAgent = {},
        onResetAgent = {}
    )
}
