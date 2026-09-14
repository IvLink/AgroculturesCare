package link.agroculturescare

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.core.usecase.UseCase

/** Как часто пересчитывается «сколько уже думает» и текущая стадия. */
private const val TICK_MILLIS = 1000L

/**
 * Состояние экрана AgroAI: индексация справочника на первом запуске, вопрос, ответ.
 *
 * Use case'ы приходят ПРОВАЙДЕРАМИ, а не готовыми объектами, и это не украшательство. Сборка
 * `AskAgentUseCase` тянет за собой GemmaEngine (2.6 ГБ, 15 с на GPU-бэкенде), а
 * `PrepareKnowledgeUseCase` — эмбеддер (118 МБ ONNX). ViewModel создаётся на главном потоке, и
 * получи она их через конструктор — приложение открывалось бы в ANR. С провайдером тяжёлое
 * собирается уже внутри корутины, там, где им и место.
 */
class AgentViewModel(
    private val prepareKnowledge: () -> UseCase<Unit, Boolean>,
    private val askAgent: () -> UseCase<AskAgentParams, String>,
    private val progress: AgentProgressReader
) : ViewModel() {

    private val _state = MutableStateFlow<AgentUiState>(AgentUiState.PreparingKnowledge)
    val state: StateFlow<AgentUiState> = _state.asStateFlow()

    private var running: Job? = null

    /** Проиндексирован ли справочник в этом процессе — от этого зависит, куда ведёт [reset]. */
    private var knowledgeReady = false

    init {
        prepare()
    }

    fun onUIEvent(event: AgentUIEvent) {
        when (event) {
            is AgentUIEvent.OnAsk -> ask(event.question)
            AgentUIEvent.OnCancel -> cancel()
            AgentUIEvent.OnReset -> reset()
        }
    }

    private fun prepare() {
        running = viewModelScope.launch {
            _state.value = AgentUiState.PreparingKnowledge
            _state.value = resolve(prepareKnowledge).execute(Unit)
                .fold(
                    onSuccess = {
                        knowledgeReady = true
                        AgentUiState.Idle
                    },
                    onFailure = { failure -> AgentUiState.Failure(describe(failure)) }
                )
        }
    }

    private fun ask(question: String) {
        val query = question.trim()
        if (query.isEmpty()) return

        running = viewModelScope.launch {
            val startedAt = TimeSource.Monotonic.markNow()
            /*
             * Тикер обновляет и счётчик секунд, и стадию — одним опросом раз в секунду вместо
             * подписки на два источника. Стадия меняется в лучшем случае раз в десятки секунд
             * (столько идёт один инструмент), так что секундной точности здесь с запасом.
             */
            val ticker = launch {
                while (true) {
                    _state.value = AgentUiState.Thinking(
                        question = query,
                        stage = progress.state.value.runningTool?.let(::toolStage) ?: AgentStage.Reasoning,
                        elapsedSeconds = startedAt.elapsedNow().inWholeSeconds
                    )
                    delay(TICK_MILLIS)
                }
            }

            val result = try {
                resolve(askAgent).execute(AskAgentParams(query = query))
            } finally {
                ticker.cancel()
            }

            /*
             * BaseUseCase заворачивает вызов в runCatching, а тот ловит и CancellationException —
             * то есть отменённый запуск возвращается сюда обычным Result.failure. Без этой
             * проверки нажатие «Отмена» дорисовывало бы поверх экрана ошибку, которой не было.
             */
            ensureActive()

            _state.value = result.fold(
                onSuccess = { answer ->
                    AgentUiState.Answer(
                        question = query,
                        text = answer,
                        sources = progress.state.value.usedTools.mapNotNull(::toolStage)
                    )
                },
                onFailure = { failure -> AgentUiState.Failure(describe(failure)) }
            )
        }
    }

    /**
     * Отмена работающего запуска. Состояние ставим здесь, а не в корутине: отменённая корутина до
     * своего конца уже не доберётся.
     */
    private fun cancel() {
        running?.cancel()
        running = null
        _state.value = AgentUiState.Idle
    }

    /**
     * Сборка use case'а — это загрузка модели, а `viewModelScope` работает на главном потоке.
     * Провайдер сам по себе от ANR не спасает: он лишь откладывает загрузку, а выполнить её всё
     * равно надо там, где блокировка никому не мешает.
     */
    private suspend fun <T> resolve(provider: () -> T): T = withContext(Dispatchers.Default) { provider() }

    /**
     * Возврат к вопросу — из ответа и из ошибки.
     *
     * Если справочник так и не проиндексировался, «к вопросу» возвращаться некуда: `searchKnowledge`
     * будет отдавать пустоту, а агент — отвечать по одному интернету, не сообщая об этом. Поэтому
     * такой сброс повторяет индексацию, а не делает вид, что всё готово.
     */
    private fun reset() {
        if (knowledgeReady) _state.value = AgentUiState.Idle else prepare()
    }
}

/*
 * ExceptionsResolver сводит всё к BusinessException, у которого текст — это message исходного
 * исключения. Показываем его как есть: на этом этапе приложением пользуемся мы сами, и «Модель не
 * найдена: /data/... — см. README» полезнее, чем вежливое «что-то пошло не так».
 */
private fun describe(failure: Throwable): String =
    failure.message?.takeIf { it.isNotBlank() } ?: failure::class.simpleName.orEmpty()
