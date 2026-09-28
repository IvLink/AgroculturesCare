package link.agroculturescare

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview

/**
 * Точка входа UI, общая для Android и iOS. Держит два входа сразу:
 *
 * - основной, пошаговый: болезнь -> справочник -> препараты -> расчёт. Инструмент на каждом шаге
 *   вызывает экран, а не модель;
 * - вспомогательный, за кнопкой в тулбаре: ручной ввод болезни или свободный вопрос агенту Koog.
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
    onDiagnosisUIEvent: (DiagnosisUIEvent) -> Unit,
    agent: AgentUiState,
    onAgentUIEvent: (AgentUIEvent) -> Unit,
    cameraPreview: @Composable () -> Unit = { ScanPlaceholder() },
    cameraAction: (@Composable (Float) -> Unit)? = null,
    cameraFeedback: (@Composable () -> Unit)? = null
) {
    MaterialTheme {
        var agentOpen by remember { mutableStateOf(false) }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (agentOpen) "Вопрос или болезнь" else "AgroAI") },
                    actions = {
                        /*
                         * Кружок под знаком: без фона он терялся на светлом тулбаре — на скриншоте
                         * его было почти не видно.
                         */
                        FilledIconButton(
                            onClick = { agentOpen = !agentOpen },
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Text(
                                text = if (agentOpen) "✕" else "?",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
            }
        ) { padding ->
            /*
             * consumeWindowInsets обязателен рядом с padding(padding): Scaffold уже отдал отступ
             * под навигационную панель, а imePadding() внутри экрана меряет клавиатуру от самого
             * низа окна — то есть ВКЛЮЧАЯ ту же панель. Без пометки «этот отступ уже учтён» они
             * складываются, и над клавиатурой остаётся пустая белая полоса высотой с навбар
             * (видно на скриншоте формы расчёта).
             */
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
            ) {
                if (agentOpen) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (agent is AgentUiState.Idle && diagnosis.busy == null &&
                            diagnosis.diagnosis == null && diagnosis.error == null
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                                DiseaseInput { disease ->
                                    agentOpen = false
                                    onDiagnosisUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
                                }
                            }
                        }
                        AgentScreen(
                            uiState = agent,
                            onUIEvent = onAgentUIEvent,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    DiagnosisScreen(
                        state = diagnosis,
                        onUIEvent = onDiagnosisUIEvent,
                        cameraPreview = cameraPreview,
                        cameraAction = cameraAction,
                        cameraFeedback = cameraFeedback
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
        onDiagnosisUIEvent = {},
        agent = AgentUiState.Idle,
        onAgentUIEvent = {}
    )
}
