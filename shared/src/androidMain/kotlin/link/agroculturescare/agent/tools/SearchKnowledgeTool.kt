package link.agroculturescare.agent.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONSerializer
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.rag.model.SearchKnowledgeParams
import link.agroculturescare.rag.retrieval.buildContext

@Serializable
data class SearchKnowledgeArgs(
    @property:LLMDescription(
        "Поисковый запрос для локальной агрономической базы знаний: болезни, симптомы, " +
            "возбудители, условия развития, меры борьбы, лечение, профилактика."
    )
    val query: String,
    @property:LLMDescription("Максимальное число результатов")
    val maxResults: Int = 5
)

class SearchKnowledgeTool(
    private val useCase: SearchKnowledgeUseCase
) : Tool<SearchKnowledgeArgs, String>(
    argsType = typeToken<SearchKnowledgeArgs>(),
    resultType = typeToken<String>(),
    name = "searchKnowledge",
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
        val result = useCase.execute(SearchKnowledgeParams(query = args.query, maxResults = args.maxResults))
        val documents = result.getOrElse { exception ->
            return "Поиск по локальной базе знаний сейчас недоступен: ${exception.message}"
        }
        return buildContext(documents)
    }

    override fun encodeResultToString(result: String, serializer: JSONSerializer): String = result
}
