package link.agroculturescare.agent.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONSerializer
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.model.SearchKnowledgeParams
import link.agroculturescare.agent.llm.KNOWLEDGE_RESULT_CHARS
import link.agroculturescare.rag.retrieval.buildContext

@Serializable
data class SearchKnowledgeArgs(
    @property:LLMDescription(
        "Поисковый запрос для локальной агрономической базы знаний: болезни, симптомы, " +
            "возбудители, условия развития, меры борьбы, лечение, профилактика."
    )
    val query: String
)

class SearchKnowledgeTool(
    private val useCase: UseCase<SearchKnowledgeParams, List<RetrievedDocument>>
) : Tool<SearchKnowledgeArgs, String>(
    argsType = typeToken<SearchKnowledgeArgs>(),
    resultType = typeToken<String>(),
    name = SEARCH_KNOWLEDGE_TOOL,
    description = """
        Ищет информацию в локальной агрономической базе знаний (проиндексированные документы):
        болезни, симптомы, возбудители, условия развития, меры борьбы, лечение, профилактика.
        Не используй для актуальных цен или наличия препаратов — для этого есть webSearch.
    """.trimIndent()
) {

    /*
     * Результат отдаётся модели через buildContext (маркеры [title=]/[section=] и разделитель
     * "---"), а не голым joinToString: без границ между записями справочника модель приписывает
     * факты одной болезни другой — см. docs/rag-cross-contamination.md.
     */
    override suspend fun execute(args: SearchKnowledgeArgs): String {
        val result = useCase.execute(SearchKnowledgeParams(query = args.query))
        val documents = result.getOrElse { exception ->
            return "Поиск по локальной базе знаний сейчас недоступен: ${exception.message}"
        }
        /*
         * Бюджет модели известен инструменту намеренно. Без него результат резался по хвосту уже у
         * клиента: на живом вопросе про лечение крапчатости так пропали «Симптомы» и «Меры борьбы»,
         * а модель об этом даже не узнала. buildContext вместо этого кладёт фрагменты целиком и
         * прямо перечисляет, что не поместилось.
         */
        return buildContext(documents, budgetChars = KNOWLEDGE_RESULT_CHARS)
    }

    override fun encodeResultToString(result: String, serializer: JSONSerializer): String = result
}
