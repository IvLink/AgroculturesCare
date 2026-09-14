package link.agroculturescare.agent.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONSerializer
import link.agroculturescare.agent.WebSearchCitations
import link.agroculturescare.agent.llm.WEB_RESULT_CHARS
import link.agroculturescare.agent.llm.truncate
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult

@Serializable
data class WebSearchArgs(
    /*
     * Правило про переносчика продублировано здесь, а не только в описании инструмента. Описание
     * длинное и стоит в шапке, а запрос модель составляет на несколько ходов позже, когда до
     * начала сессии уже не дотягивается: замер показал запрос «фунравурус крапчатость листьев
     * томата купить» — и выдуманное слово, и поиск по названию вируса, оба правила нарушены.
     * Описание параметра рендерится вплотную к имени инструмента и коротко, поэтому доходит.
     */
    @property:LLMDescription(
        "Товарный запрос из 2-5 слов ТОЛЬКО из слов вопроса и обычных терминов, без выдуманных " +
            "слов: средство + от чего + \"купить\". Против вируса препаратов нет — ищи " +
            "инсектицид против переносчика (\"инсектицид белокрылка купить\")."
    )
    val query: String,
    @property:LLMDescription("Свежесть результатов: \"d\" (сутки), \"w\" (неделя, по умолчанию), \"m\" (месяц)")
    val recency: String? = null
)

class WebSearchTool(
    private val useCase: UseCase<SearchWebParams, List<WebSearchResult>>,
    private val citations: WebSearchCitations
) : Tool<WebSearchArgs, String>(
    argsType = typeToken<WebSearchArgs>(),
    resultType = typeToken<String>(),
    name = WEB_SEARCH_TOOL,
    description = """
        Товарные предложения из Google Shopping: цены, магазины, где купить. Для содержания
        справочника есть searchKnowledge.

        query — КОРОТКИЙ товарный запрос из 2-5 слов: средство + от чего + "купить", например
        "фунгицид фитофтороз купить". Не полный вопрос пользователя и не про услуги: каталог не
        знает запросов вроде "цена обработки 10 соток". Слова бери из вопроса и обычных терминов;
        выдуманное слово не находит ничего.

        Сначала посмотри, ЧТО назвал возбудителем справочник, и ищи против него:
        - гриб или бактерия — "фунгицид <болезнь> купить";
        - вирус — препарата против вируса нет: возьми переносчика (белокрылка, тля, трипс) и ищи
          "инсектицид <переносчик> купить";
        - нарушение питания (например кальциевое голодание при вершинной гнили) — ищи удобрение:
          "кальциевое удобрение томат купить".
        Возбудитель неизвестен — скажи, что подходящего препарата нет, и не ищи наугад.

        Если выдача не по теме вопроса (аптечные лекарства вместо средств защиты растений), это
        равносильно отсутствию ответа: честно скажи, что подходящих препаратов не нашлось, вместо
        того чтобы выдавать найденное за ответ.

        Названы конкретные препараты — ищи КАЖДЫЙ отдельно: "Ревус Топ купить".

        В ОТВЕТЕ не перечисляй предложения и не пиши цены: их покажут отдельно. Ограничься одной
        фразой о том, что нашлось и подходит ли оно.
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
         * URL модели не показываем вовсе — она его не перепишет (см. WebSearchCitations). Вместо
         * него номер, по которому настоящую ссылку подставим мы. Побочный выигрыш: одно
         * предложение занимает ~100 символов вместо ~400, и в бюджет влезают все пять, а не два.
         */
        val numbers = citations.register(
            results.map { WebSearchCitations.Citation(title = it.title, url = it.url, details = it.snippet) }
        )
        /*
         * Модели идут ТОЛЬКО названия. Цены, магазины и ссылки она не увидит — и потому не сможет
         * их переврать: на живом прогоне из пяти предложений у неё вышли «287779 грн» вместо
         * 287,79, «Podorozhnykua» вместо Podorozhnyk.ua и «Маккневин капсулы No3030» вместо
         * названия товара. Названия нужны, чтобы она могла заметить, что выдача не по теме
         * (лекарства для людей вместо фунгицидов) и честно об этом сказать.
         */
        val rendered = results.mapIndexed { index, offer -> "[${numbers[index]}] ${offer.title}" }
        /*
         * Запрет стоит ПОСЛЕ списка, а не перед ним. Перед списком модель его прочитывала и всё
         * равно переписывала названия — с ошибками вроде «Фунгингіцицид» и «Syenta». К концу
         * входа внимание у неё выше, и это дешевле любой попытки вычистить эхо постфактум.
         */
        return truncate(
            "Найдено предложений: ${results.size}.\n" +
                rendered.joinToString("\n") +
                "\n\nНазвания выше даны только чтобы ты понял, подходит ли выдача. НЕ " +
                "переписывай их в ответ и не пиши цены: полный список со ссылками и ценами " +
                "пользователь увидит сам. Скажи одной фразой, что нашлось и подходит ли это.",
            WEB_RESULT_CHARS
        )
    }

    override fun encodeResultToString(result: String, serializer: JSONSerializer): String = result
}
