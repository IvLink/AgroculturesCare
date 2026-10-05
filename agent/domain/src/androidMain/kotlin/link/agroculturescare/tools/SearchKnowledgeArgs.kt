package link.agroculturescare.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import kotlinx.serialization.Serializable

@Serializable
data class SearchKnowledgeArgs(
    @property:LLMDescription(
        "Поисковый запрос для локальной агрономической базы знаний: болезни, симптомы, " +
            "возбудители, условия развития, меры борьбы, лечение, профилактика."
    )
    val query: String
)
