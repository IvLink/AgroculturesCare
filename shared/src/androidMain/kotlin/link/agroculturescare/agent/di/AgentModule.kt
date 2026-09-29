package link.agroculturescare.agent.di

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.features.eventHandler.feature.handleEvents
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import kotlinx.coroutines.Dispatchers
import link.agroculturescare.agent.AgentProgress
import link.agroculturescare.agent.WebSearchCitations
import link.agroculturescare.agent.data.repository.AgroAgentRepositoryImpl
import link.agroculturescare.agent.domain.AgentUseCasesImpl
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.agent.domain.repository.AgroAgentRepository
import link.agroculturescare.agent.domain.usecase.AskAgentUseCase
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.agent.llm.LiteRtLmClient
import link.agroculturescare.agent.llm.LiteRtLmProvider
import link.agroculturescare.agent.llm.gemma4E2B
import link.agroculturescare.agent.tools.CalculateDoseTool
import link.agroculturescare.agent.tools.SearchKnowledgeTool
import link.agroculturescare.agent.tools.WebSearchTool
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * Системный промпт — только маршрутизация и правила ответа. Всё, что относится к ОДНОМУ
 * инструменту (как составлять запрос, что делать с его выдачей), живёт в описании этого
 * инструмента — так же, как в MiniRAG, и по той же причине: правило рядом со своим инструментом
 * не разъезжается с ним при правке.
 *
 * Длина здесь не косметика. Промпт и описания инструментов — это ШАПКА, которая занимает место в
 * окне 4096 токенов ПОСТОЯННО, на каждом ходу. Замер: 5340 символов шапки — это 1537 токенов, то
 * есть 43% окна, ещё до вопроса и до единого результата поиска. Каждая лишняя строка здесь
 * отнимается у ответа.
 */
internal val AGENT_SYSTEM_PROMPT = """
    Ты агроном-консультант. Отвечай по-русски.

    Порядок работы:
    1. searchKnowledge — что это за болезнь, симптомы, возбудитель, переносчик, меры борьбы.
    2. webSearch — только если спросили про цену, наличие или где купить. Составляй запрос ПОСЛЕ
       того, как справочник сказал, что это за болезнь: препарат ищут против конкретной причины.
    3. calculateDose — только когда конкретная норма расхода уже известна.

    Результат searchKnowledge — фрагменты записей справочника, разделённые "---", в шапке
    [title=...] с названием болезни. Бери факты ТОЛЬКО из фрагментов, где title совпадает с
    болезнью из вопроса. Не переноси факт с одной болезни на другую, даже если оба фрагмента
    оказались в одном результате поиска.

    Если данных не хватает, но их может дать инструмент — ВЫЗОВИ его. Не пиши "я могу поискать" и
    не проси пользователя принести результаты: вызывать инструменты — твоя работа.

    Не выдумывай цены, наличие, нормы расхода и другие конкретные факты. Если инструмент не вернул
    то, что отвечает на вопрос, — честно скажи, что не нашёл, и не заменяй это своими знаниями.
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
    factoryOf(::AgentUseCasesImpl) bind AgentUseCases::class
    single { LiteRtLmClient(get()) }
    single { AgentProgress() }
    single<AgentProgressReader> { get<AgentProgress>() }
    single { WebSearchCitations() }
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
    factory { SearchKnowledgeTool(get<SearchKnowledgeUseCase>()) }
    factory { WebSearchTool(get<SearchWebUseCase>(), get()) }
    factory { CalculateDoseTool(get<CalculateDoseUseCase>()) }
    factory<AgroAgentRepository> {
        AgroAgentRepositoryImpl(
            agent = get(),
            engine = get(),
            client = get(),
            citations = get()
        )
    }
    factory {
        AskAgentUseCase(
            repository = get(),
            context = Dispatchers.Default,
            resolver = get()
        )
    }
}
