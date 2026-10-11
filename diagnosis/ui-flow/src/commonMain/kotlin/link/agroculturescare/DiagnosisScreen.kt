package link.agroculturescare

import link.agroculturescare.error.UIError
import link.agroculturescare.error.UIErrorFeedback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/*
 * Единицы: слева код, который понимает CalculateDoseUseCase, справа подпись для человека. Держать
 * их парой, а не переводить туда-обратно, — иначе перевод рано или поздно разъедется с расчётом.
 */
/** Одна высота на все крупные кнопки шага: разнобой на экране виден сразу. */
private val STEP_BUTTON_HEIGHT = 52.dp

private val AREA_UNITS = listOf("m2" to "м²", "sotka" to "сотки", "ha" to "га")
private val DOSE_UNITS = listOf("l" to "л", "ml" to "мл", "kg" to "кг", "g" to "г")

/**
 * Пошаговый экран: диагноз -> препараты -> расчёт.
 *
 * Экран НАКАПЛИВАЕТСЯ сверху вниз: каждый выполненный шаг остаётся на месте, а следующий
 * открывается кнопкой. Так это нарисовано в плане и так работает вся логика: инструмент вызывает
 * кнопка, а не модель.
 *
 * Поле болезни — временная замена детектора (Track B). Когда камера появится, сюда придёт метка
 * распознавания, а поле уйдёт.
 */
@Composable
fun DiagnosisScreen(
    state: DiagnosisUiState,
    onUIEvent: (DiagnosisUIEvent) -> Unit,
    cameraPreview: @Composable () -> Unit,
    cameraAction: (@Composable (Float) -> Unit)? = null,
    cameraFeedback: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    if (state.busy == Busy.PreparingKnowledge) {
        StepProgress("Готовлю базу знаний...\nПервый запуск: справочник индексируется целиком.")
        return
    }

    val blocking = state.uiError as? UIError.Blocking
    if (blocking != null) {
        Box(modifier.fillMaxSize().padding(16.dp)) {
            UIErrorFeedback(blocking, onRetry = { onUIEvent(DiagnosisUIEvent.OnRetry) })
        }
        return
    }

    /** Камера занимает экран, действие и результат находятся внизу; на iOS остаётся ручной ввод. */
    if (state.diagnosis == null && state.error == null && state.busy == null) {
        var bottomHeightPx by remember { mutableIntStateOf(0) }
        var viewportSize by remember { mutableStateOf(IntSize.Zero) }
        val focus = cameraFocusBounds(
            viewportSize.width.toFloat(), viewportSize.height.toFloat(),
            0f, bottomHeightPx.toFloat()
        )
        val centerYFraction = if (viewportSize.height > 0) {
            (focus.top + focus.side / 2f) / viewportSize.height
        } else 0.5f
        Box(modifier = modifier.fillMaxSize().onSizeChanged { viewportSize = it }) {
            cameraPreview()
            if (cameraAction != null) {
                CameraFocusOverlay(
                    frame = focus,
                    modifier = Modifier.matchParentSize()
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { bottomHeightPx = it.height }
                    .imePadding()
                    .padding(16.dp)
            ) {
                cameraFeedback?.let { feedback ->
                    feedback()
                    Spacer(Modifier.height(8.dp))
                }
                if (cameraAction != null) {
                    cameraAction(centerYFraction)
                } else {
                    DiseaseInput(onDiagnose = { onUIEvent(DiagnosisUIEvent.OnDiagnose(it)) })
                }
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            /*
             * imePadding: без него открытая клавиатура закрывает поля формы расчёта, и ввести
             * норму расхода нельзя — поймано живым вводом, второе число уехало в первое поле.
             */
            .imePadding()
            .verticalScroll(scrollState)
            .padding(16.dp)
    ) {
        state.diagnosis?.let { diagnosis -> DiagnosisCard(disease = state.disease, body = diagnosis) }

        // Keep actions mounted: removing them during a request shrinks scroll range and jumps the viewport.
        if (state.canFindProducts) {
            Spacer(Modifier.height(12.dp))
            StepButton(
                text = "НАЙТИ ПРЕПАРАТЫ",
                onClick = { onUIEvent(DiagnosisUIEvent.OnFindProducts) },
                enabled = state.busy == null,
            )
        }

        state.noProducts?.let { reason ->
            Spacer(Modifier.height(12.dp))
            SectionCard(title = "Препараты", body = reason)
        }

        if (state.offers.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            OffersCard(state.offers)
        }

        if (state.canCalculate) {
            Spacer(Modifier.height(12.dp))
            StepButton(
                text = "РАССЧИТАТЬ",
                onClick = { onUIEvent(DiagnosisUIEvent.OnShowDoseForm) },
                enabled = state.busy == null,
            )
        }

        if (state.doseFormVisible) {
            Spacer(Modifier.height(12.dp))
            DoseForm { area, areaUnit, rate, doseUnit ->
                onUIEvent(
                    DiagnosisUIEvent.OnCalculate(
                        area = area,
                        areaUnit = areaUnit,
                        rate = rate,
                        doseUnit = doseUnit
                    )
                )
            }
        }

        state.calculation?.let { result ->
            Spacer(Modifier.height(12.dp))
            SectionCard(title = "Расчёт", body = result)
        }

        if (state.diagnosis != null || state.error != null) {
            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = { onUIEvent(DiagnosisUIEvent.OnReset) },
                enabled = state.busy == null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(STEP_BUTTON_HEIGHT)
            ) {
                Text(AppStrings.diagnosisRestart)
            }
        }
        // Append transient feedback after stable content; never scroll to the error automatically.
        if (state.busy != null) {
            Spacer(Modifier.height(12.dp))
            StepProgress("${busyLabel(state.busy)} ${state.elapsedSeconds} с")
        }
        state.uiError?.let { error ->
            Spacer(Modifier.height(12.dp))
            UIErrorFeedback(error,
                onRetry = if (state.canRetryError) ({ onUIEvent(DiagnosisUIEvent.OnRetry) }) else null,
                onDismiss = { onUIEvent(DiagnosisUIEvent.OnDismissError) })
        }
    }
}

@Composable
fun DiseaseInput(onDiagnose: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            var disease by remember { mutableStateOf("") }
            val submit = {
                if (disease.isNotBlank()) {
                    keyboard?.hide()
                    focusManager.clearFocus()
                    onDiagnose(disease)
                }
            }

            OutlinedTextField(
                value = disease,
                onValueChange = { disease = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(AppStrings.diagnosisInputLabel) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() })
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = submit,
                enabled = disease.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(STEP_BUTTON_HEIGHT)
            ) {
                Text(AppStrings.diagnosisConfirm)
            }
        }
    }
}

/**
 * Поля расчёта. Норма расхода вводится руками, а не берётся из справочника: конкретное «X л/га»
 * там есть далеко не у каждой записи, а считать по выдуманной норме хуже, чем не считать вовсе.
 */
@Composable
private fun DoseForm(onCalculate: (String, String, String, String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            var area by remember { mutableStateOf("") }
            var areaUnit by remember { mutableStateOf("sotka") }
            var rate by remember { mutableStateOf("") }
            var doseUnit by remember { mutableStateOf("l") }

            Text(AppStrings.diagnosisDoseTitle, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = area,
                onValueChange = { area = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(AppStrings.diagnosisAreaLabel) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            Spacer(Modifier.height(8.dp))
            UnitPicker(value = areaUnit, options = AREA_UNITS, onPick = { areaUnit = it })
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = rate,
                onValueChange = { rate = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(AppStrings.diagnosisRateLabel) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            Spacer(Modifier.height(8.dp))
            UnitPicker(value = doseUnit, options = DOSE_UNITS, onPick = { doseUnit = it })
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { onCalculate(area, areaUnit, rate, doseUnit) },
                enabled = area.isNotBlank() && rate.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(STEP_BUTTON_HEIGHT)
            ) {
                Text(AppStrings.diagnosisCalculate)
            }
        }
    }
}

/**
 * Выбор единицы кнопками: вариантов три-четыре, выпадающий список ради них — лишняя механика.
 *
 * Подписи русские и короткие, кнопки на всю ширину строки. В первой версии они стояли рядом с
 * полем ввода и были такими узкими, что «sotka» переносилось в три строки: «so tk a».
 */
@Composable
private fun UnitPicker(value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEachIndexed { index, (code, label) ->
            if (index > 0) Spacer(Modifier.width(8.dp))
            val text: @Composable () -> Unit = {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            if (code == value) {
                Button(onClick = { onPick(code) }, modifier = Modifier.weight(1f)) { text() }
            } else {
                OutlinedButton(onClick = { onPick(code) }, modifier = Modifier.weight(1f)) { text() }
            }
        }
    }
}

/**
 * Список предложений. Строится приложением из данных каталога, а не пересказывается моделью:
 * двухмиллиардная Gemma искажает и цены, и названия, и ссылки (замеры в docs/function-calling.md).
 */
@Composable
private fun OffersCard(offers: List<ProductOffer>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(AppStrings.diagnosisOffersTitle, style = MaterialTheme.typography.titleMedium)
            offers.forEach { offer ->
                Spacer(Modifier.height(10.dp))
                Text(
                    text = markdownToAnnotated("[${offer.title}](${offer.url})"),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (offer.details.isNotBlank()) {
                    Text(offer.details, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/**
 * Карточка диагноза. Название болезни вынесено в собственный заголовок и с заглавной буквы: в
 * первой версии оно шло тем же стилем, что и подписи остальных карточек, и вопрос визуально
 * терялся в ответе.
 */
@Composable
private fun DiagnosisCard(disease: String, body: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = disease.replaceFirstChar { it.uppercaseChar() },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text(markdownToAnnotated(body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun SectionCard(title: String, body: String, error: Boolean = false) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (error) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        } else {
            CardDefaults.cardColors()
        }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(markdownToAnnotated(body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(STEP_BUTTON_HEIGHT)
    ) {
        Text(text)
    }
}

@Composable
private fun StepProgress(message: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.width(16.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun busyLabel(busy: Busy): String = when (busy) {
    Busy.PreparingKnowledge -> "Готовлю базу знаний,"
    Busy.Diagnosing -> "Ищу в справочнике и формирую ответ,"
    Busy.SearchingProducts -> "Ищу препараты в продаже,"
    Busy.Calculating -> "Считаю,"
}
