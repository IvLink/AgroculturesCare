package link.agroculturescare.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.agent.di.AGENT_SYSTEM_PROMPT
import link.agroculturescare.agent.llm.LiteRtLmClient
import link.agroculturescare.agent.llm.LiteRtLmProvider
import link.agroculturescare.agent.llm.gemma4E2B
import link.agroculturescare.agent.tools.CalculateDoseTool
import link.agroculturescare.agent.tools.SearchKnowledgeTool
import link.agroculturescare.core.di.coreModule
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
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Живая проверка function calling через Koog + LiteRtLmClient (см. класс — prompted tool calling
 * поверх голого text-in/text-out Gemma 4 E2B, никакой нативной поддержки function calling нет).
 * Надёжность самого промптового формата для 2B-модели не гарантирована заранее — этот тест
 * реально её проверяет, а не только компилирует. Raw-ответы модели логируются в LiteRtLmClient
 * (logcat) — если тест упадёт, там видно, распарсился ли <tool_call> вообще.
 *
 * Проверяем именно МЕХАНИЗМ (модель сформировала валидный <tool_call>, Koog его распарсил и
 * выполнил, результат вернулся в модель, та дала финальный текстовый ответ), а не фактическую
 * корректность ответа. По логам (см. историю) модель реально вызвала searchKnowledge с разумным
 * query и получила контекст из PDF — но даже с полным продовым системным промптом (см.
 * AGENT_SYSTEM_PROMPT) финальный ответ иногда путает возбудителя фитофтороза с возбудителями
 * ДРУГИХ болезней документа (вирус крапчатости, Pseudomonas) — это отдельная, уже известная
 * проблема качества retrieval/синтеза у 2B-модели (см. cross-contamination предупреждение в
 * RagRepository/eval-questions.md), а не поломка function calling. Чинить её — отдельная задача.
 *
 * webSearch не подключён здесь намеренно — требует реального SERPER_API_KEY, которого у
 * инструментированного теста нет (см. WebSearchLiveTest, где ключ приходит через -e аргумент).
 * Эта проверка — только searchKnowledge + calculateDose, обе не требуют сети.
 */
@RunWith(AndroidJUnit4::class)
class AgentIntegrationTest {

    @Test
    fun answersQuestionAboutIndexedPdfThroughToolCalling() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val testDataModule = module {
            single<Context> { context }
            single { MultilingualE5Embedder.fromAssets(get()) }
            single { VectorStore(get(), dbName = "agent_integration_test_${System.currentTimeMillis()}") }
            single { GemmaEngine.fromFile(get(), llmBackendOf(LLM_BACKEND)) }
            single { PdfReader(get()) }
            // Тот же режим reranker'а, что у приложения (см. generateTestSecrets).
            single { RerankMode.valueOf(RERANK_MODE) }
            ragRepositoryModule()
        }
        val doseModule = module {
            factory { CalculateDoseUseCase(context = Dispatchers.Default, resolver = get()) }
        }
        val koin = koinApplication {
            modules(coreModule, testDataModule, module { ragDomainModule() }, doseModule)
        }.koin

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        koin.get<IndexDocumentUseCase>().execute(IndexDocumentParams(filePath = pdfFile.absolutePath)).getOrThrow()

        val gemmaEngine = koin.get<GemmaEngine>()
        val tools: List<Tool<*, *>> = listOf(
            SearchKnowledgeTool(koin.get<SearchKnowledgeUseCase>()),
            CalculateDoseTool(koin.get<CalculateDoseUseCase>())
        )
        val agent = AIAgent(
            promptExecutor = MultiLLMPromptExecutor(mapOf(LiteRtLmProvider to LiteRtLmClient(gemmaEngine))),
            llmModel = gemma4E2B,
            toolRegistry = ToolRegistry { tools(tools) },
            // Полный продовый системный промпт (AgentModule), а не урезанная заглушка — иначе тест
            // проверяет не ту конфигурацию, что реально пойдёт в приложение, и не ловит cross-
            // contamination между разделами документа (см. eval-questions.md/docstring RagRepository).
            systemPrompt = AGENT_SYSTEM_PROMPT,
            maxIterations = 12
        )

        val answer = agent.run("Какой возбудитель фитофтороза томата?")

        println("========== AGENT FINAL ANSWER ==========")
        println(answer)
        println("=========================================")

        /*
         * Сначала — что перед нами вообще ОТВЕТ, а не невыполненный вызов инструмента.
         *
         * Проверка появилась после ложно-зелёного прогона: модель выдала
         * `<tool_call>{"tool": "searchKnowledge", "args": {"query": "фитофтороз томата"}>` с
         * выродившимся в `>` закрывающим тегом, разбор не удался, и Koog отдал этот JSON как
         * финальный ответ. Тест прошёл — потому что искомая подстрока «фитофтор» нашлась внутри
         * самого сломанного вызова. То есть проверка механизма проходила ровно в том случае,
         * когда механизм не сработал.
         */
        assertTrue(
            !answer.contains("tool_call") && !answer.contains("\"tool\"") && !answer.trimStart().startsWith("{"),
            "Агент вернул невыполненный вызов инструмента вместо ответа — значит <tool_call> не " +
                "распарсился (сырую выдачу модели ищи в logcat, LiteRtLmClient): $answer"
        )

        /*
         * Ищем ВОЗБУДИТЕЛЯ, а не название болезни. «фитофтор» искать нельзя: это слово есть в самом
         * вопросе, поэтому его содержит и отказ «в контексте нет данных о фитофторозе» — проверка
         * прошла бы на ответе, для которого поиск ничего не дал. `Phytophthora infestans` в вопросе
         * не встречается: оно может прийти в ответ только из найденного в PDF фрагмента, и это же
         * делает утверждение доказательством, что результат инструмента доехал до модели.
         */
        val namesRightPathogen = answer.contains("Phytophthora", ignoreCase = true) ||
            answer.contains("infestans", ignoreCase = true) ||
            answer.contains("инфестанс", ignoreCase = true)
        val namesForeignPathogen = answer.contains("ToMoV", ignoreCase = true) ||
            answer.contains("Pseudomonas", ignoreCase = true)

        assertTrue(
            namesRightPathogen && !namesForeignPathogen,
            "Ожидали ответ про возбудителя ИМЕННО фитофтороза, без возбудителей других болезней " +
                "справочника (ToMoV/Pseudomonas — это крапчатость листьев и бактериальная " +
                "точечность, см. docs/rag-cross-contamination.md) — получили: $answer"
        )

        koin.get<VectorStore>().close()
        gemmaEngine.close()
    }
}
