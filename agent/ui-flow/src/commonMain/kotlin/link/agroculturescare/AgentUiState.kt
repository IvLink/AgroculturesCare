package link.agroculturescare

import androidx.compose.runtime.Immutable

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
