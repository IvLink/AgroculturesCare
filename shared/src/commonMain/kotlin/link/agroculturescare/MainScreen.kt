package link.agroculturescare

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview

/**
 * Точка входа UI, общая для Android и iOS. Держит два входа сразу:
 *
 * - основной, пошаговый: болезнь -> справочник -> препараты -> расчёт. Инструмент на каждом шаге
 *   вызывает экран, а не модель;
 * - вспомогательный, за кнопкой в тулбаре: свободный вопрос, который обрабатывает агент Koog.
 *
 * Почему так, а не всё через агента — см. поправку по итогам Фазы 3 в плане и
 * docs/function-calling.md: двухмиллиардная Gemma на телефоне пишет вызовы инструментов текстом и
 * ошибается, а пошаговый поток эту необходимость снимает вовсе.
 *
 * Состояния приходят снаружи: на Android их держат DiagnosisViewModel и AgentViewModel, потому что
 * за ними стоят LiteRT-LM и Koog, а их в commonMain нет — под iOS LiteRT-LM доступен только из
 * Swift и всё ещё Early Preview (см. план).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    diagnosis: DiagnosisUiState,
    onDiagnose: (String) -> Unit,
    onFindProducts: () -> Unit,
    onShowDoseForm: () -> Unit,
    onCalculate: (String, String, String, String) -> Unit,
    onResetDiagnosis: () -> Unit,
    agent: AgentUiState,
    onAsk: (String) -> Unit,
    onCancelAgent: () -> Unit,
    onResetAgent: () -> Unit,
    cameraPreview: @Composable () -> Unit = { ScanPlaceholder() }
) {
    MaterialTheme {
        var agentOpen by remember { mutableStateOf(false) }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (agentOpen) "Свой вопрос" else "AgroAI") },
                    actions = {
                        IconButton(onClick = { agentOpen = !agentOpen }) {
                            Text(if (agentOpen) "✕" else "?")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                if (agentOpen) {
                    AgentScreen(
                        uiState = agent,
                        onAsk = onAsk,
                        onCancel = onCancelAgent,
                        onReset = onResetAgent
                    )
                } else {
                    DiagnosisScreen(
                        state = diagnosis,
                        onDiagnose = onDiagnose,
                        onFindProducts = onFindProducts,
                        onShowDoseForm = onShowDoseForm,
                        onCalculate = onCalculate,
                        onReset = onResetDiagnosis,
                        cameraPreview = cameraPreview
                    )
                }
            }
        }
    }
}

@Composable
@Preview
private fun MainScreenPreview() {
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
