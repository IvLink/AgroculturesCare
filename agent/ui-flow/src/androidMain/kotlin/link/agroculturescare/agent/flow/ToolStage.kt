package link.agroculturescare.agent.flow

import link.agroculturescare.AgentStage

import link.agroculturescare.agent.tools.CALCULATE_DOSE_TOOL
import link.agroculturescare.agent.tools.SEARCH_KNOWLEDGE_TOOL
import link.agroculturescare.agent.tools.WEB_SEARCH_TOOL

/**
 * Инструмент агента -> то, что видит пользователь. null означает «такого инструмента мы не знаем»:
 * это не ошибка, а честный ответ — незнакомое имя не превращаем ни в стадию, ни в источник, иначе
 * в «Источниках» появится строка, за которой ничего не стоит.
 */
internal fun toolStage(toolName: String): AgentStage? = when (toolName) {
    SEARCH_KNOWLEDGE_TOOL -> AgentStage.Knowledge
    WEB_SEARCH_TOOL -> AgentStage.Web
    CALCULATE_DOSE_TOOL -> AgentStage.Dose
    else -> null
}
