package link.agroculturescare.diagnosis.flow

import link.agroculturescare.Busy
import link.agroculturescare.DiagnosisSnapshot
import link.agroculturescare.DiagnosisUIEvent
import link.agroculturescare.DiagnosisUiState
import link.agroculturescare.ProductOffer
import link.agroculturescare.diagnosis.model.BuildProductSearchParams

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.dose.formatDose
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.web.model.SearchWebParams

private const val TICK_MILLIS = 1000L

/** Ключ снимка в SavedStateHandle. См. [DiagnosisSnapshot] — зачем снимок вообще нужен. */
private const val SNAPSHOT_KEY = "diagnosis"
private const val PENDING_ID = "diagnosis.pendingId"
private const val PENDING_DISEASE = "diagnosis.pendingDisease"
private const val COMPLETED_ID = "diagnosis.completedId"

private val SNAPSHOT_FORMAT = Json { ignoreUnknownKeys = true }

private const val NO_PRODUCTS_FOR_VIRUS =
    "Препаратов против самого вируса не существует, а переносчик в справочнике не указан — " +
        "искать в продаже нечего. Помогают только меры борьбы выше."

/**
 * Пошаговый поток: диагноз -> препараты -> расчёт.
 *
 * Инструмент на каждом шаге вызывает ЭКРАН, а не модель. Koog здесь не участвует: он нужен ровно
 * для того, чтобы решала модель, а на телефоне двухмиллиардная Gemma этот выбор надёжно не делает
 * — она пишет вызовы текстом и ошибается (см. docs/function-calling.md и поправку в плане). Агент
 * остался вторым входом, за кнопкой «Задать свой вопрос».
 *
 * Обращение к модели за весь сценарий одно — на шаге 1. Шаг 2 это HTTP-запрос, шаг 3 арифметика.
 *
 * Use case'ы лениво доступны через [DiagnosisUseCases]. Их сборка тянет GemmaEngine и эмбеддер:
 * свойства агрегата разрешаются на рабочем dispatcher, а не при создании ViewModel на Main.
 */
class DiagnosisViewModel(
    private val saved: SavedStateHandle,
    private val useCases: DiagnosisUseCases
) : ViewModel() {

    private val _state = MutableStateFlow(DiagnosisUiState())
    val state: StateFlow<DiagnosisUiState> = _state.asStateFlow()

    /** Фрагменты справочника с шага 1 — из них строится товарный запрос шага 2. */
    private var documents: List<RetrievedDocument> = emptyList()
    private var running: Job? = null
    private var knowledgeReady = false

    init {
        val restored = restore()
        if (restored == null || saved.get<String>(PENDING_ID) != null) {
            prepare()
        } else {
            documents = restored.documents
            _state.value = restored.toState()
        }
        keepSnapshot()
    }

    /** Retains the route request until preparation succeeds, and rejects delivery of the same ID twice. */
    fun onIncomingDiagnosis(requestId: String, disease: String) {
        if (requestId == saved.get<String>(COMPLETED_ID) || disease.isBlank()) return
        if (requestId != saved.get<String>(PENDING_ID)) {
            saved[PENDING_ID] = requestId
            saved[PENDING_DISEASE] = disease
        }
        if (!knowledgeReady && _state.value.busy != Busy.PreparingKnowledge) prepare()
        deliverPendingDiagnosis()
    }

    private fun deliverPendingDiagnosis() {
        if (!knowledgeReady || running?.isActive == true) return
        val id = saved.get<String>(PENDING_ID) ?: return
        val disease = saved.get<String>(PENDING_DISEASE) ?: return
        val work = diagnose(disease) ?: return
        work.invokeOnCompletion { failure ->
            if (failure == null && saved.get<String>(PENDING_ID) == id) {
                saved[COMPLETED_ID] = id
                saved.remove<String>(PENDING_ID)
                saved.remove<String>(PENDING_DISEASE)
            }
        }
    }

    fun onUIEvent(event: DiagnosisUIEvent) {
        when (event) {
            is DiagnosisUIEvent.OnDiagnose -> diagnose(event.disease)
            DiagnosisUIEvent.OnFindProducts -> findProducts()
            DiagnosisUIEvent.OnShowDoseForm -> showDoseForm()
            is DiagnosisUIEvent.OnCalculate -> calculate(
                areaValue = event.area,
                areaUnit = event.areaUnit,
                doseRate = event.rate,
                doseUnit = event.doseUnit
            )
            DiagnosisUIEvent.OnReset -> reset()
        }
    }

    /**
     * Снимок с прошлой жизни процесса, если он был.
     *
     * Базу знаний при восстановлении НЕ готовим: шагам 2 и 3 она не нужна (это HTTP-запрос и
     * арифметика), а её подготовка — это загрузка эмбеддера и проверка индекса, то есть спиннер
     * поверх уже готового ответа. Она пройдёт при «Начать заново», как и на первом запуске:
     * [reset] видит `knowledgeReady == false` и зовёт [prepare].
     */
    private fun restore(): DiagnosisSnapshot? {
        val stored = saved.get<String>(SNAPSHOT_KEY) ?: return null
        return runCatching { SNAPSHOT_FORMAT.decodeFromString<DiagnosisSnapshot>(stored) }.getOrNull()
    }

    /**
     * Держит снимок в актуальном состоянии.
     *
     * Пишем по изменению самого снимка, а не по каждому обновлению состояния: тикер шага дёргает
     * состояние раз в секунду, а в снимке секунд нет, и сериализовать одно и то же незачем.
     */
    private fun keepSnapshot() = viewModelScope.launch {
        _state.map { DiagnosisSnapshot.of(it, documents) }
            .distinctUntilChanged()
            .collect { snapshot ->
                saved[SNAPSHOT_KEY] = snapshot?.let(SNAPSHOT_FORMAT::encodeToString)
            }
    }

    private fun prepare() {
        running = viewModelScope.launch {
            _state.value = DiagnosisUiState(busy = Busy.PreparingKnowledge)
            resolve { useCases.prepare }.execute(Unit)
                .onSuccess {
                    knowledgeReady = true
                    _state.update { it.copy(busy = null) }
                    running = null
                    deliverPendingDiagnosis()
                }
                .onFailure { failure -> fail(failure) }
        }
    }

    /** Шаг 1. [disease] — то, что даст детектор; пока его нет, это текст из поля. */
    private fun diagnose(disease: String): Job? {
        val name = disease.trim()
        if (name.isEmpty() || !knowledgeReady || running?.isActive == true) return null

        running = step(Busy.Diagnosing) {
            _state.value = DiagnosisUiState(busy = Busy.Diagnosing, disease = name)
            val query = resolve { useCases.buildDiagnosisQuery }.execute(name).getOrThrow()
            val answer = resolve { useCases.ask }
                .execute(AskKnowledgeParams(query = query))
                .getOrThrow()
            documents = answer.documents
            _state.update { it.copy(busy = null, diagnosis = answer.text) }
        }
        return running
    }

    /** Шаг 2. Запрос строится из метаданных найденной записи, а не из текста ответа модели. */
    private fun findProducts() {
        running = step(Busy.SearchingProducts) {
            val query = resolve { useCases.buildProductQuery }
                .execute(BuildProductSearchParams(_state.value.disease, documents)).getOrThrow()
            if (query == null) {
                _state.update { it.copy(busy = null, noProducts = NO_PRODUCTS_FOR_VIRUS) }
                return@step
            }
            val results = resolve { useCases.search }
                .execute(SearchWebParams(query = query)).getOrThrow()
            _state.update { current ->
                current.copy(
                    busy = null,
                    offers = results.map { ProductOffer(it.title, it.url, it.snippet) },
                    noProducts = if (results.isEmpty()) "Поиск не вернул предложений." else null
                )
            }
        }
    }

    private fun showDoseForm() = _state.update { it.copy(doseFormVisible = true) }

    /** Шаг 3. Чистая арифметика — ни модели, ни сети. */
    private fun calculate(areaValue: String, areaUnit: String, doseRate: String, doseUnit: String) {
        val area = areaValue.replace(',', '.').toDoubleOrNull()
        val rate = doseRate.replace(',', '.').toDoubleOrNull()
        if (area == null || rate == null) {
            _state.update { it.copy(error = "Площадь и норма расхода должны быть числами.") }
            return
        }

        running = step(Busy.Calculating) {
            val result = resolve { useCases.calculate }.execute(
                CalculateDoseParams(
                    areaValue = area,
                    areaUnit = areaUnit,
                    doseRatePerHa = rate,
                    doseUnit = doseUnit
                )
            ).getOrThrow()
            _state.update { it.copy(busy = null, doseFormVisible = false, calculation = formatDose(result)) }
        }
    }

    /** Сброс к вводу болезни. Индексацию не повторяем, если она уже прошла. */
    private fun reset() {
        saved.remove<String>(PENDING_ID)
        saved.remove<String>(PENDING_DISEASE)
        running?.cancel()
        running = null
        if (knowledgeReady) _state.value = DiagnosisUiState(busy = null) else prepare()
    }

    /**
     * Общая обвязка шага: счётчик секунд, снятие ошибки, перевод исключения в сообщение.
     *
     * Тикер опрашивает раз в секунду, а не подписывается на второй источник: на телефоне шаг идёт
     * десятки секунд, и секундной точности хватает с запасом.
     */
    private fun step(busy: Busy, block: suspend () -> Unit): Job = viewModelScope.launch {
        val startedAt = TimeSource.Monotonic.markNow()
        _state.update { it.copy(busy = busy, error = null, elapsedSeconds = 0) }
        val ticker = launch {
            while (true) {
                delay(TICK_MILLIS)
                _state.update { it.copy(elapsedSeconds = startedAt.elapsedNow().inWholeSeconds) }
            }
        }
        try {
            block()
        } catch (failure: Throwable) {
            ensureActive()
            fail(failure)
        } finally {
            ticker.cancel()
        }
    }

    private fun fail(failure: Throwable) {
        _state.update {
            it.copy(busy = null, error = failure.message?.takeIf(String::isNotBlank) ?: "Не получилось")
        }
    }

    /**
     * Получение ленивого свойства UseCases тянет модель; `viewModelScope` работает на Main.
     * Разрешаем свойство агрегата на рабочем dispatcher до вызова execute().
     */
    private suspend fun <T> resolve(provider: () -> T): T = withContext(Dispatchers.Default) { provider() }
}
