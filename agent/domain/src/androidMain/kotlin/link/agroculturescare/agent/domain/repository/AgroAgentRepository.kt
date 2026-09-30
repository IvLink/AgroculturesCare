package link.agroculturescare.agent.domain.repository

interface AgroAgentRepository {
    suspend fun ask(query: String): String
}
