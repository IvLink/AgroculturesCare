package link.agroculturescare.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.io.File
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.agent.di.AGENT_SYSTEM_PROMPT
import link.agroculturescare.agent.WebSearchCitations
import link.agroculturescare.agent.llm.LiteRtLmClient
import link.agroculturescare.agent.llm.LiteRtLmProvider
import link.agroculturescare.agent.llm.gemma4E2B
import link.agroculturescare.agent.tools.CalculateDoseTool
import link.agroculturescare.agent.tools.SearchKnowledgeTool
import link.agroculturescare.agent.tools.WebSearchTool
import link.agroculturescare.SERPER_API_KEY
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.document.PdfReader
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.RERANK_MODE
import link.agroculturescare.rag.di.ragRepositoryModule
import link.agroculturescare.rag.rerank.RerankMode
import link.agroculturescare.rag.di.ragDomainModule
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.domain.usecase.IndexDocumentUseCase
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.rag.model.IndexDocumentParams
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.web.domain.repository.WebSearchRepository
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import link.agroculturescare.web.model.SerperConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

private data class EvalQuestion(val category: String, val text: String)

/*
 * Источник истины — docs/eval-questions.md (набор, который прогонялся вручную на MiniRAG).
 * Держать синхронно с ним руками: 10 коротких строк не стоят отдельной сборочной механики
 * по копированию markdown в test assets.
 */
private val EVAL_QUESTIONS = listOf(
    EvalQuestion("RAG", "Какие основные симптомы и меры борьбы с фитофторозом томата?"),
    EvalQuestion("вне домена", "Что такое мнемоника?"),
    EvalQuestion("вне домена", "Что такое склероциальное увядание и как с ним бороться?"),
    EvalQuestion("вне домена", "Что такое антракноз и как с ним бороться?"),
    EvalQuestion("RAG+web", "Как избавиться от фитофтороза и сколько это будет стоить?"),
    EvalQuestion("RAG+web", "У томата крапчатость листьев, чем лечить, что по стоимости?"),
    EvalQuestion("RAG+web", "Почему у томата черная ножка, как и чем устранить, какие затраты?"),
    EvalQuestion("web", "Какие препараты для борьбы с фитофторозом сейчас доступны?"),
    EvalQuestion(
        "web",
        "Какой из этих препаратов от фитофтороза лучше выбрать: Карбіон (фунгицид), " +
            "Ревус Топ (фунгицид), Вальтер (фунгицид), Курзат Р (фунгицид)?"
    ),
    EvalQuestion("web+расчёт", "Сколько будет стоить обработать 10 соток томата от фитофтороза?")
)

/**
 * Не pass/fail-тест качества, а прогон eval-набора: корректность ответов на большинство этих
 * вопросов оценивается человеком, а не ассертом. Тест падает только на реальных сбоях (исключение
 * или пустой ответ), всё остальное печатает в logcat для разбора.
 *
 * Один прогон агента занимает минуты (см. docs/function-calling.md), поэтому набор гоняется
 * порциями: `-e evalFrom 0 -e evalTo 3` (индексы EVAL_QUESTIONS, evalTo не включается).
 * Ключ Serper для webSearch — `-e serperApiKey <ключ>`; без него webSearch не подключается и
 * вопросы про цены заведомо не имеют шанса ответиться.
 *
 * adb shell am instrument -w -e class link.agroculturescare.agent.AgentEvalTest \
 *   -e evalFrom 0 -e evalTo 4 -e serperApiKey <ключ> \
 *   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class AgentEvalTest {

    @Test
    fun runsEvalQuestionsThroughAgent() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        val from = arguments.getString("evalFrom")?.toIntOrNull() ?: 0
        val to = arguments.getString("evalTo")?.toIntOrNull() ?: EVAL_QUESTIONS.size
        /*
         * -e question "..." — прогнать ОДИН произвольный вопрос вместо набора. Нужно, когда
         * пользователь приносит живой сбой: разбирать его надо на его вопросе, а не на похожем.
         */
        val adHoc = arguments.getString("question")?.let { EvalQuestion("вручную", it) }
        // Ключ по умолчанию приезжает из local.properties (см. generateTestSecrets), аргумент
        // инструментации оставлен как переопределение — например, чтобы прогнать без webSearch.
        val serperApiKey = arguments.getString("serperApiKey") ?: SERPER_API_KEY

        val context = instrumentation.targetContext
        val testDataModule = module {
            single<Context> { context }
            single { MultilingualE5Embedder.fromFiles(get()) }
            single { VectorStore(get(), dbName = "agent_eval_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get(), llmBackendOf(LLM_BACKEND)) }
            single { PdfReader(get()) }
            // Тот же режим reranker'а, что у приложения (см. generateTestSecrets).
            single { RerankMode.valueOf(RERANK_MODE) }
            ragRepositoryModule()
            factory { CalculateDoseUseCase(context = Dispatchers.Default, resolver = get()) }
        }
        val koin = koinApplication {
            modules(coreModule, testDataModule, module { ragDomainModule() })
        }.koin

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        koin.get<IndexDocumentUseCase>().execute(IndexDocumentParams(filePath = pdfFile.absolutePath)).getOrThrow()

        val gemmaEngine = koin.get<GemmaEngine>()
        /*
         * Свои цитаты, а не из графа: тест собирает агента руками, и разделять состояние с
         * приложением ему незачем. Ссылки подставляются в ответ здесь же — в приложении это
         * делает AgroAgentRepository, мимо которого eval идёт.
         */
        val citations = WebSearchCitations()
        val tools: MutableList<Tool<*, *>> = mutableListOf(
            SearchKnowledgeTool(koin.get<SearchKnowledgeUseCase>()),
            CalculateDoseTool(koin.get<CalculateDoseUseCase>())
        )
        if (!serperApiKey.isNullOrBlank()) {
            tools += WebSearchTool(
                useCase = SearchWebUseCase(
                    repository = WebSearchRepository(createHttpClient(), SerperConfig(apiKey = serperApiKey)),
                    context = Dispatchers.Default,
                    resolver = koin.get<ExceptionsResolver>()
                ),
                citations = citations
            )
        }
        val agent = AIAgent(
            promptExecutor = MultiLLMPromptExecutor(mapOf(LiteRtLmProvider to LiteRtLmClient(gemmaEngine))),
            llmModel = gemma4E2B,
            toolRegistry = ToolRegistry { tools(tools) },
            systemPrompt = AGENT_SYSTEM_PROMPT,
            maxIterations = 12
        )

        println("[eval] инструментов: ${tools.size}, webSearch: ${!serperApiKey.isNullOrBlank()}")

        val questions = adHoc?.let { listOf(it) }
            ?: EVAL_QUESTIONS.subList(from, minOf(to, EVAL_QUESTIONS.size))

        val failures = mutableListOf<String>()
        for ((index, question) in questions.withIndex()) {
            val startedAt = System.currentTimeMillis()
            citations.runStarted()
            val answer = runCatching { citations.apply(agent.run(question.text)) }
                .getOrElse { exception ->
                    failures += "[$index] ${question.text} -> ${exception::class.simpleName}: ${exception.message}"
                    "!!! ИСКЛЮЧЕНИЕ: ${exception::class.simpleName}: ${exception.message}"
                }
            val seconds = (System.currentTimeMillis() - startedAt) / 1000

            println("========== EVAL [$index] ${question.category} (${seconds}s) ==========")
            println("ВОПРОС: ${question.text}")
            println("ОТВЕТ: $answer")
            println("========== END EVAL [$index] ==========")

            if (answer.isBlank()) failures += "[$index] ${question.text} -> пустой ответ"

            /*
             * Невыполненный вызов инструмента — это не ответ, а поломка разбора. Раньше eval
             * требовал лишь «не упало и не пусто», а сырой <tool_call> оба условия выполняет
             * (см. docs/function-calling.md). Формы, которые проверка обязана ловить, перечислены
             * в [looksLikeUnexecutedToolCall].
             */
            if (looksLikeUnexecutedToolCall(answer)) {
                failures += "[$index] ${question.text} -> вернулся невыполненный вызов инструмента: " +
                    answer.take(200)
            }
        }

        koin.get<VectorStore>().close()
        gemmaEngine.close()

        assertTrue(
            failures.isEmpty(),
            "Часть вопросов не отработала (исключение/пустой ответ):\n${failures.joinToString("\n")}"
        )
    }
}

private fun createHttpClient(): HttpClient = HttpClient(CIO) {
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; explicitNulls = false })
    }
    install(HttpTimeout) {
        requestTimeoutMillis = 15_000L
        connectTimeoutMillis = 5_000L
        socketTimeoutMillis = 15_000L
    }
}

private val TOOL_NAMES = listOf("searchKnowledge", "webSearch", "calculateDose")

/**
 * Похож ли «ответ» на невыполненный вызов инструмента.
 *
 * Проверка `contains("tool_call") || contains("\"tool\"")` оказалась дырявой: модель выносит имя
 * инструмента ЗА пределы JSON, и тогда в тексте нет ни одной из этих подстрок. Дословная выдача
 * POCO F3 — пять вопросов eval-набора из десяти:
 *
 *     searchKnowledge,{"query": "фитофтороз томата"}
 *     searchKnowledge{query: "антракноз"}
 *     webSearch{"query": "фунгицид томат крапчатость листьев купить"}
 *
 * Прогон при этом был ЗЕЛЁНЫМ и вдобавок «ускорился» вдвое — агент обрывался на первом же шаге.
 * То есть проверка пропустила ровно тот случай, ради которого писалась.
 *
 * Имя инструмента ищем только вплотную к открывающей скобке: в связном ответе модель может
 * упомянуть инструмент словами («я искал через searchKnowledge, но ничего не нашёл»), и такой
 * текст — нормальный ответ, а не поломка.
 */
internal fun looksLikeUnexecutedToolCall(answer: String): Boolean =
    answer.contains("tool_call") ||
        answer.contains("\"tool\"") ||
        answer.trimStart().startsWith("{") ||
        TOOL_NAMES.any { name ->
            /*
             * После имени инструмента — открывающая скобка ИЛИ пара `ключ=`. Второе добавлено
             * после того, как проверка пропустила восьмую форму: `searchKnowledge,query="..."/>`
             * скобок не содержит вовсе, и три вопроса eval-набора вернули сырой вызов при зелёном
             * прогоне. Разделитель и `=`, и `:` — модель пишет обоими. Опять тот же класс ошибки:
             * проверка ловила формы, которые мы уже знали.
             */
            Regex("""\b${Regex.escape(name)}\s*,?\s*(?:[{(]|[A-Za-z_][A-Za-z0-9_]*\s*[:=])""")
                .containsMatchIn(answer)
        }
