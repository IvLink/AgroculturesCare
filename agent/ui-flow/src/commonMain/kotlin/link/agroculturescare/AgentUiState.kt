package link.agroculturescare

import androidx.compose.runtime.Immutable

/**
 * Чем агент занят в конкретный момент. Экран не знает ни про Koog, ни про имена инструментов —
 * перевод «имя инструмента -> стадия» делает Android-сторона (см. toolStage), потому что
 * инструменты живут там же, где агент.
 */
enum class AgentStage {
    /** Считает сама модель: префилл вопроса или генерация ответа. */
    Reasoning,
    Knowledge,
    Web,
    Dose
}

@Immutable
sealed interface AgentUiState {

    /**
     * Первый запуск: индексируем встроенный справочник. Отдельное состояние, потому что это
     * минуты, а не мгновение, и молчащий экран в это время выглядит как зависшее приложение.
     */
    data object PreparingKnowledge : AgentUiState

    /** Ждём вопроса. */
    data object Idle : AgentUiState

    /**
     * Агент работает. [elapsedSeconds] показываем не для красоты: ответ на устройстве занимает
     * десятки секунд, и без счётчика неотличимо, идёт ли работа вообще.
     */
    data class Thinking(
        val question: String,
        val stage: AgentStage,
        val elapsedSeconds: Long
    ) : AgentUiState

    /**
     * [sources] — инструменты, которыми агент реально воспользовался за этот запуск. Не догадка по
     * тексту ответа: сам ответ приходит голой строкой, и по нему нельзя понять, откуда взяты факты.
     */
    data class Answer(
        val question: String,
        val text: String,
        val sources: List<AgentStage>
    ) : AgentUiState

    data class Failure(val message: String) : AgentUiState
}
