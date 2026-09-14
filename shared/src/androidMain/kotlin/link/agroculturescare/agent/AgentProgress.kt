package link.agroculturescare.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.agent.model.AgentRunProgress

/**
 * Ход текущего запуска агента, наблюдаемый снаружи.
 *
 * Нужен потому, что `agent.run(query)` — это одна suspend-функция, которая на устройстве считает
 * минуту-другую и всё это время не говорит ничего. Без неё экран показывает крутилку без единого
 * слова о происходящем, хотя внутри агента как раз есть что показать: он ходит в справочник, в
 * интернет и в калькулятор дозы, и каждый такой поход — десятки секунд.
 *
 * Заполняется из событий Koog (см. EventHandler в AgentModule), а не из наших вызовов: события
 * приходят из того же места, где инструменты реально исполняются, и не могут разойтись с
 * действительностью.
 */
class AgentProgress : AgentProgressReader {

    private val _state = MutableStateFlow(AgentRunProgress())
    override val state: StateFlow<AgentRunProgress> = _state.asStateFlow()

    /** Новый запуск — счётчик инструментов начинается заново, а не копится между вопросами. */
    fun runStarted() {
        _state.value = AgentRunProgress()
    }

    fun toolStarted(name: String) {
        _state.update { progress ->
            AgentRunProgress(
                runningTool = name,
                usedTools = if (name in progress.usedTools) progress.usedTools else progress.usedTools + name
            )
        }
    }

    /** Инструмент отработал (успешно или нет) — дальше снова считает модель. */
    fun toolFinished() {
        _state.update { progress -> progress.copy(runningTool = null) }
    }
}
