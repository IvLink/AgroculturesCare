package link.agroculturescare.agent.model

import androidx.compose.runtime.Immutable

/**
 * Что агент делает прямо сейчас и чем уже успел воспользоваться за текущий запуск.
 *
 * @param runningTool имя инструмента, который выполняется в эту секунду, или null — значит
 *   работает сама модель (префилл или генерация).
 * @param usedTools инструменты этого запуска в порядке первого вызова. Это единственный честный
 *   источник для строки «Источники» под ответом: агент возвращает только текст, и по нему нельзя
 *   узнать, смотрел ли он в справочник, в интернет или ни туда, ни туда.
 */
@Immutable
data class AgentRunProgress(
    val runningTool: String? = null,
    val usedTools: List<String> = emptyList()
)
