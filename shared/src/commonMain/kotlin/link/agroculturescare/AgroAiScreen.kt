package link.agroculturescare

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/**
 * Чистый UI-слой AgroAI: не знает ни о Koog, ни о LiteRT-LM, ни о CameraX. Всё приходит снаружи —
 * состояние, обратные вызовы и превью камеры (на Android его подставляет scan, на iOS это
 * заглушка, т.к. камера туда ещё не портирована — см. план, Track B).
 *
 * Кнопки "Сканировать" тут пока нет: детектор болезни — это Track B, и нажимать её было бы не на
 * что. Вопрос вводится текстом — то самое место, куда Track B потом подставит запрос, собранный по
 * распознанной болезни (в плане это "Query Builder").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgroAiScreen(
    uiState: AgroUiState,
    onAsk: (String) -> Unit,
    onCancel: () -> Unit,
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
            if (uiState is AgroUiState.Idle) {
                cameraPreview()
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                /*
                 * Плоский when, а не AnimatedContent с кросс-фейдом, как было раньше: пока агент
                 * думает, состояние обновляется раз в секунду (счётчик), и AnimatedContent на
                 * каждый тик перекрашивал бы карточку — его пришлось бы затыкать contentKey.
                 * Анимация того не стоит.
                 */
                when (uiState) {
                    is AgroUiState.PreparingKnowledge -> ProgressCard(
                        message = "Готовлю базу знаний...\n" +
                            "Первый запуск: справочник индексируется целиком, это долго."
                    )

                    is AgroUiState.Idle -> QuestionCard(onAsk = onAsk)

                    is AgroUiState.Thinking -> ProgressCard(
                        message = "${stageLabel(uiState.stage)} ${uiState.elapsedSeconds} с\n" +
                            uiState.question,
                        onCancel = onCancel
                    )

                    is AgroUiState.Answer -> AnswerCard(state = uiState, onReset = onReset)

                    is AgroUiState.Failure -> FailureCard(
                        message = uiState.message,
                        onReset = onReset
                    )
                }
            }
        }
    }
}

@Composable
private fun QuestionCard(onAsk: (String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(20.dp)) {
            var question by remember { mutableStateOf("") }

            OutlinedTextField(
                value = question,
                onValueChange = { question = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Вопрос про болезнь, лечение или препараты") },
                /*
                 * singleLine, иначе Enter вставляет перевод строки, хотя на клавиатуре нарисована
                 * кнопка «отправить»: ImeAction.Send в многострочном поле задаёт вид кнопки, но не
                 * поведение Enter. Поймано живым вводом с телефона — вопрос уезжал на вторую строку
                 * вместо отправки.
                 */
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onAsk(question) })
            )
            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = { onAsk(question) },
                enabled = question.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("Спросить", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** onCancel = null — стадия, которую прервать нечем (индексация справочника). */
@Composable
private fun ProgressCard(message: String, onCancel: (() -> Unit)? = null) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.width(24.dp))
                Text(text = message, style = MaterialTheme.typography.titleMedium)
            }
            if (onCancel != null) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Отмена")
                }
            }
        }
    }
}

@Composable
private fun AnswerCard(state: AgroUiState.Answer, onReset: () -> Unit) {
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
            Text(text = state.question, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(12.dp))

            /*
             * Ответ модели — Markdown: жирные заголовки разделов и ссылки на товары. Сырым текстом
             * пользователь видел звёздочки, а ссылку нельзя было нажать.
             */
            Text(
                text = markdownToAnnotated(state.text),
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(modifier = Modifier.height(16.dp))

            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            /*
             * Пустой список — не оговорка, а факт: агент ответил, не заглянув ни в справочник, ни в
             * интернет. Пользователю это важнее знать, чем нам — об этом умолчать.
             */
            Text(
                text = if (state.sources.isEmpty()) {
                    "Источники: только знания модели, инструменты не вызывались"
                } else {
                    "Источники: " + state.sources.joinToString { sourceLabel(it) }
                },
                style = MaterialTheme.typography.labelMedium
            )
            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onReset,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("НОВЫЙ ВОПРОС")
            }
        }
    }
}

@Composable
private fun FailureCard(message: String, onReset: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(
            modifier = Modifier
                .padding(20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = "Не получилось",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(12.dp))

            Text(text = message, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = onReset,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("ЕЩЁ РАЗ")
            }
        }
    }
}

private fun stageLabel(stage: AgentStage): String = when (stage) {
    AgentStage.Reasoning -> "Думаю,"
    AgentStage.Knowledge -> "Ищу в справочнике,"
    AgentStage.Web -> "Смотрю, что есть в продаже,"
    AgentStage.Dose -> "Считаю дозировку,"
}

private fun sourceLabel(stage: AgentStage): String = when (stage) {
    AgentStage.Reasoning -> "знания модели"
    AgentStage.Knowledge -> "локальный справочник"
    AgentStage.Web -> "веб-поиск"
    AgentStage.Dose -> "расчёт дозировки"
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
