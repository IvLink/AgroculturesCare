package link.agroculturescare.agent.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONSerializer
import link.agroculturescare.agent.llm.WEB_RESULT_CHARS
import link.agroculturescare.agent.llm.truncate
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import link.agroculturescare.web.model.SearchWebParams

@Serializable
data class WebSearchArgs(
    @property:LLMDescription(
        "Короткий товарный запрос (2-5 слов): тип средства/действующее вещество + от чего/для " +
            "чего + \"купить\". НЕ полный вопрос пользователя — поиск по товарным каталогам " +
            "плохо работает с вопросом-предложением."
    )
    val query: String,
    @property:LLMDescription("Свежесть результатов: \"d\" (сутки), \"w\" (неделя, по умолчанию), \"m\" (месяц)")
    val recency: String? = null
)

class WebSearchTool(
    private val useCase: SearchWebUseCase
) : Tool<WebSearchArgs, String>(
    argsType = typeToken<WebSearchArgs>(),
    resultType = typeToken<String>(),
    name = WEB_SEARCH_TOOL,
    description = """
        Ищет актуальные товарные предложения (цены, магазины) в интернете (Google Shopping).
        Используй для цен, наличия и мест покупки препаратов. Не используй для вопросов о
        содержании локального документа — для этого есть searchKnowledge. Цену/наличие из
        результата не выдавай как гарантированный факт — это данные каталога на момент поиска.
    """.trimIndent()
) {

    override suspend fun execute(args: WebSearchArgs): String {
        val result = useCase.execute(SearchWebParams(query = args.query, recency = args.recency))
        val results = result.getOrElse { exception ->
            return "Веб-поиск сейчас недоступен: ${exception.message}. " +
                "Не делай выводов о цене или наличии из своих знаний."
        }
        if (results.isEmpty()) {
            return "Поиск не вернул результатов. Не делай выводов о цене или наличии."
        }
        /*
         * Режем здесь, а не полагаемся на слепую обрезку клиента: результатов несколько, и обрубок
         * последнего из них модели ни к чему. Отбор по границе результата оставляет целые записи,
         * а бюджет webSearch вдвое меньше общего — см. WEB_RESULT_CHARS.
         */
        val entries = results.map { r -> "Title: ${r.title}\nURL: ${r.url}\nSnippet: ${r.snippet}" }
        val kept = mutableListOf<String>()
        var used = 0
        for (entry in entries) {
            val cost = entry.length + if (kept.isEmpty()) 0 else 2
            if (kept.isNotEmpty() && used + cost > WEB_RESULT_CHARS) break
            kept += entry
            used += cost
        }
        return truncate(kept.joinToString("\n\n"), WEB_RESULT_CHARS)
    }

    override fun encodeResultToString(result: String, serializer: JSONSerializer): String = result
}
