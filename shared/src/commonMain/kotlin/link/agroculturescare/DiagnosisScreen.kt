package link.agroculturescare

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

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
    onDiagnose: (String) -> Unit,
    onFindProducts: () -> Unit,
    onShowDoseForm: () -> Unit,
    onCalculate: (area: String, areaUnit: String, rate: String, doseUnit: String) -> Unit,
    onReset: () -> Unit,
    cameraPreview: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.busy == Busy.PreparingKnowledge) {
        StepProgress("Готовлю базу знаний...\nПервый запуск: справочник индексируется целиком.")
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        if (state.diagnosis == null) {
            /*
             * Превью камеры стоит там, где потом появится распознавание: детектор (Track B) отдаст
             * метку болезни в то же место, куда сейчас её вводят руками, и поле уйдёт.
             */
            Box(modifier = Modifier.fillMaxWidth().height(180.dp)) { cameraPreview() }
            Spacer(Modifier.height(12.dp))
            DiseaseInput(enabled = state.busy == null, onDiagnose = onDiagnose)
        } else {
            SectionCard(title = state.disease, body = state.diagnosis)
        }

        state.error?.let { message ->
            Spacer(Modifier.height(12.dp))
            SectionCard(title = "Не получилось", body = message, error = true)
        }

        if (state.busy != null) {
            Spacer(Modifier.height(12.dp))
            StepProgress("${busyLabel(state.busy)} ${state.elapsedSeconds} с")
        }

        if (state.canFindProducts && state.busy == null) {
            Spacer(Modifier.height(12.dp))
            StepButton("НАЙТИ ПРЕПАРАТЫ", onFindProducts)
        }

        state.noProducts?.let { reason ->
            Spacer(Modifier.height(12.dp))
            SectionCard(title = "Препараты", body = reason)
        }

        if (state.offers.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            OffersCard(state.offers)
        }

        if (state.canCalculate && state.busy == null) {
            Spacer(Modifier.height(12.dp))
            StepButton("РАССЧИТАТЬ", onShowDoseForm)
        }

        if (state.doseFormVisible) {
            Spacer(Modifier.height(12.dp))
            DoseForm(onCalculate)
        }

        state.calculation?.let { result ->
            Spacer(Modifier.height(12.dp))
            SectionCard(title = "Расчёт", body = result)
        }

        if (state.diagnosis != null && state.busy == null) {
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                Text("НАЧАТЬ ЗАНОВО")
            }
        }
    }
}

@Composable
private fun DiseaseInput(enabled: Boolean, onDiagnose: (String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            var disease by remember { mutableStateOf("") }

            OutlinedTextField(
                value = disease,
                onValueChange = { disease = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Болезнь или симптом") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onDiagnose(disease) })
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { onDiagnose(disease) },
                enabled = enabled && disease.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text("ОПРЕДЕЛИТЬ")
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

            Text("Расчёт количества препарата", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))

            Row {
                OutlinedTextField(
                    value = area,
                    onValueChange = { area = it },
                    modifier = Modifier.weight(2f),
                    label = { Text("Площадь") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                Spacer(Modifier.width(8.dp))
                UnitPicker(
                    value = areaUnit,
                    options = listOf("m2", "sotka", "ha"),
                    onPick = { areaUnit = it },
                    modifier = Modifier.weight(3f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Row {
                OutlinedTextField(
                    value = rate,
                    onValueChange = { rate = it },
                    modifier = Modifier.weight(2f),
                    label = { Text("Норма на га") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                Spacer(Modifier.width(8.dp))
                UnitPicker(
                    value = doseUnit,
                    options = listOf("l", "ml", "kg", "g"),
                    onPick = { doseUnit = it },
                    modifier = Modifier.weight(3f)
                )
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { onCalculate(area, areaUnit, rate, doseUnit) },
                enabled = area.isNotBlank() && rate.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text("ПОСЧИТАТЬ")
            }
        }
    }
}

/** Выбор единицы кнопками: вариантов три-четыре, выпадающий список ради них — лишняя механика. */
@Composable
private fun UnitPicker(
    value: String,
    options: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        options.forEach { option ->
            val selected = option == value
            if (selected) {
                Button(onClick = { onPick(option) }, modifier = Modifier.weight(1f)) {
                    Text(option, style = MaterialTheme.typography.labelSmall)
                }
            } else {
                OutlinedButton(onClick = { onPick(option) }, modifier = Modifier.weight(1f)) {
                    Text(option, style = MaterialTheme.typography.labelSmall)
                }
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
            Text("Найденные предложения", style = MaterialTheme.typography.titleMedium)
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
private fun StepButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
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
