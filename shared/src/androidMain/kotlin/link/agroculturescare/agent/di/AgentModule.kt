package link.agroculturescare.agent.di

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.features.eventHandler.feature.handleEvents
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import kotlinx.coroutines.Dispatchers
import link.agroculturescare.agent.AgentProgress
import link.agroculturescare.agent.domain.repository.AgroAgentRepository
import link.agroculturescare.agent.domain.usecase.AskAgentUseCase
import link.agroculturescare.agent.llm.LiteRtLmClient
import link.agroculturescare.agent.llm.LiteRtLmProvider
import link.agroculturescare.agent.llm.gemma4E2B
import link.agroculturescare.agent.tools.CalculateDoseTool
import link.agroculturescare.agent.tools.SearchKnowledgeTool
import link.agroculturescare.agent.tools.WebSearchTool
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.module

internal val AGENT_SYSTEM_PROMPT = """
    У тебя есть три инструмента.

    searchKnowledge:
    используй для информации из локальной агрономической базы знаний — болезни, симптомы,
    возбудители, условия развития, меры борьбы, лечение, профилактика, содержание документов.

    Результат searchKnowledge — это фрагменты РАЗНЫХ записей справочника, разделённые строкой
    "---", у каждого в шапке указан [title=...] с названием болезни. Отвечая про конкретную
    болезнь, бери факты (возбудителя, симптомы, меры борьбы) ТОЛЬКО из тех фрагментов, где title
    совпадает с болезнью из вопроса. Не переноси факт из фрагмента про одну болезнь на другую,
    даже если оба оказались в одном результате поиска.

    webSearch:
    используй для актуальной информации из интернета — текущие цены, наличие препаратов, где
    купить, актуальные предложения продавцов.

    В webSearch передавай КОРОТКИЙ товарный запрос из 2-5 слов: тип средства (или действующее
    вещество) + от чего + "купить". Например: "фунгицид фитофтороз купить". Не передавай туда
    полный вопрос пользователя и не спрашивай про услуги или работы — поиск идёт по товарным
    каталогам, и запрос вроде "цена обработки 10 соток от фитофтороза" не находит ничего.

    Составляй query ТОЛЬКО из слов вопроса пользователя и обычных терминов (фунгицид, инсектицид,
    название болезни, название препарата). Не склеивай новых слов: придуманное слово вроде
    "фитофторозоубийца" не находит ничего.

    Если в вопросе названы препараты (например "Ревус Топ", "Курзат Р") — ищи КАЖДЫЙ из них в
    webSearch запросом вида "Ревус Топ купить". В searchKnowledge торговых названий нет вообще,
    искать их там бесполезно — там только болезни.

    calculateDose:
    используй для расчёта количества препарата и рабочего раствора на заданную площадь, но
    только когда у тебя уже есть КОНКРЕТНАЯ норма расхода (из searchKnowledge, webSearch или от
    самого пользователя). Если нормы расхода нет ни в одном источнике — не вызывай calculateDose
    и честно скажи, что посчитать нечем.

    Если пользователь спрашивает содержание локального документа, используй searchKnowledge и НЕ
    используй webSearch. Если пользователь спрашивает актуальную цену, наличие или место покупки,
    используй webSearch. Если вопрос требует информации и из документа, и из интернета — используй
    оба инструмента. Не выдавай информацию из webSearch как информацию, содержащуюся в локальном
    документе. Не выдумывай цены, наличие или другие конкретные факты, если инструмент не вернул
    результат, который напрямую отвечает на вопрос — честно скажи, что не нашёл информацию.

    Если данных для ответа не хватает, но их может дать инструмент — ВЫЗОВИ инструмент. Не пиши
    "я могу поискать" и не проси пользователя принести тебе результаты поиска: инструменты твои,
    вызывать их — твоя работа, а не его.
""".trimIndent()

/**
 * AIAgent — single, а не factory: держит ToolRegistry и PromptExecutor, пересоздавать их на
 * каждый вопрос незачем (см. logic-koin-feature-wiring). agent.run() при этом per-call
 * stateless (история строится заново из Prompt.messages каждый раз, см. LiteRtLmClient) —
 * общий инстанс безопасно переиспользуется между независимыми вопросами.
 *
 * maxIterations занижен с дефолтных 50, но не до 6, как было сначала: Koog считает ШАГИ ГРАФА
 * (LLM -> выполнить инструмент -> отдать результат -> LLM ...), а не вызовы модели. Вопрос с
 * двумя инструментами укладывается ровно в 6 шагов, и лимит 6 обрубал агента на финишной черте —
 * ответ уже был сформирован, но наружу уходило исключение (замерено на eval-прогоне, см.
 * docs/function-calling.md). 12 шагов покрывают сценарий со всеми тремя инструментами (~8) плюс
 * запас на один сбойный вызов, и при этом остаются конечными: на on-device инференсе каждая
 * лишняя итерация — это реально потерянные секунды и батарея.
 */
val agentModule = module {
    single { LiteRtLmClient(get()) }
    single { AgentProgress() }
    /*
     * Тип указан явно: AIAgent(...) возвращает GraphAIAgent, а Koin индексирует определение по
     * КЛАССУ возвращаемого значения. Без этого граф зарегистрировал бы GraphAIAgent, а
     * AgroAgentRepository просит AIAgent — и сборка репозитория падала бы в рантайме
     * «No definition found». В тестах это не всплывало: там агент собирается руками, мимо Koin.
     */
    single<AIAgent<String, String>> {
        val progress = get<AgentProgress>()
        AIAgent(
            promptExecutor = MultiLLMPromptExecutor(mapOf(LiteRtLmProvider to get<LiteRtLmClient>())),
            llmModel = gemma4E2B,
            toolRegistry = ToolRegistry {
                tools(
                    listOf<Tool<*, *>>(
                        get<SearchKnowledgeTool>(),
                        get<WebSearchTool>(),
                        get<CalculateDoseTool>()
                    )
                )
            },
            systemPrompt = AGENT_SYSTEM_PROMPT,
            maxIterations = 12
        ) {
            /*
             * События нужны экрану: запуск агента на устройстве идёт минуту-другую, и всё это
             * время `agent.run` молчит. Берём их из Koog, а не расставляем свои отметки вокруг
             * вызова: отсюда видно, какой инструмент пошёл в работу на самом деле, а наши догадки
             * об этом разошлись бы с реальностью при первом же сбойном разборе вызова.
             */
            handleEvents {
                onAgentStarting { progress.runStarted() }
                onToolCallStarting { event -> progress.toolStarted(event.toolName) }
                onToolCallCompleted { progress.toolFinished() }
                onToolCallFailed { progress.toolFinished() }
            }
        }
    }
    factoryOf(::SearchKnowledgeTool)
    factoryOf(::WebSearchTool)
    factoryOf(::CalculateDoseTool)
    factoryOf(::AgroAgentRepository)
    factory {
        AskAgentUseCase(
            repository = get(),
            context = Dispatchers.Default,
            resolver = get()
        )
    }
}
