package link.agroculturescare.agent.domain.repository

import ai.koog.agents.core.agent.AIAgent

class AgroAgentRepository(private val agent: AIAgent<String, String>) {

    /** Каждый вызов — независимый запуск агента (sessionId не передаём, см. LiteRtLmClient). */
    suspend fun ask(query: String): String = agent.run(query)
}
