package link.agroculturescare.agent.flow

import link.agroculturescare.AgentProgressReader
import link.agroculturescare.AgentUIEvent
import link.agroculturescare.AgentUiState
import link.agroculturescare.AgentStage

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
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.core.error.rethrowIfUnrecoverable

/** Как часто пересчитывается «сколько уже думает» и текущая стадия. */
private const val TICK_MILLIS = 1000L

/**
 * Состояние экрана AgroAI: индексация справочника на первом запуске, вопрос, ответ.
 *
 * Use case'ы находятся в ленивом AgentUseCases, а не создаются в конструкторе. Сборка
 * `AskAgentUseCase` тянет за собой GemmaEngine (2.6 ГБ, 15 с на GPU-бэкенде), а
 * `PrepareKnowledgeUseCase` — эмбеддер (118 МБ ONNX). ViewModel создаётся на главном потоке, и
 * получи она их сразу — приложение открывалось бы в ANR. Свойства агрегата разрешаются в фоне.
 */
class AgentViewModel(
    private val useCases: AgentUseCases,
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
            AgentUIEvent.OnRetry -> retry()
            AgentUIEvent.OnDismissError -> {
                val current = _state.value as? AgentUiState.Question
                if (current != null) _state.value = current.copy(uiError = null)
            }
        }
    }

    private fun prepare() {
        if (running?.isActive == true) return
        running = viewModelScope.launch {
            _state.value = AgentUiState.PreparingKnowledge
            try {
                resolve { useCases.prepare }.execute(Unit).getOrThrow()
                ensureActive()
                knowledgeReady = true
                _state.value = AgentUiState.Idle
            } catch (failure: Exception) {
                failure.rethrowIfUnrecoverable()
                ensureActive()
                _state.value = failure.asAgentPreparationFailure()
            }
        }
    }

    private fun ask(question: String) {
        val query = question.trim()
        if (query.isEmpty() || !knowledgeReady || running?.isActive == true) return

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
                resolve { useCases.ask }.execute(AskAgentParams(query = query))
            } catch (failure: Exception) {
                failure.rethrowIfUnrecoverable()
                Result.failure(failure)
            } finally {
                ticker.cancel()
            }

            // Also protects against custom UseCase implementations returning after cancellation.
            ensureActive()

            _state.value = result.fold(
                onSuccess = { answer ->
                    AgentUiState.Answer(
                        question = query,
                        text = answer,
                        sources = progress.state.value.usedTools.mapNotNull(::toolStage)
                    )
                },
                onFailure = { failure -> failure.asAgentFailure(query) }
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
     * Получение ленивого свойства агрегата может загрузить модель. `viewModelScope` работает на
     * Main, поэтому читаем свойство на рабочем dispatcher, до вызова execute().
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
        running?.cancel()
        running = null
        if (knowledgeReady) _state.value = AgentUiState.Idle else prepare()
    }

    private fun retry() {
        if (!knowledgeReady) { prepare(); return }
        val question = when (val current = _state.value) {
            is AgentUiState.Question -> current.question
            is AgentUiState.Failure -> current.question
            else -> null
        }
        question?.let(::ask)
    }
}
