package link.agroculturescare.agent

import ai.koog.agents.core.tools.Tool
import ai.koog.prompt.Prompt
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.lazyOf
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.agent.di.AGENT_SYSTEM_PROMPT
import link.agroculturescare.agent.llm.LiteRtLmClient
import link.agroculturescare.agent.llm.gemma4E2B
import link.agroculturescare.agent.tools.CalculateDoseTool
import link.agroculturescare.agent.tools.SearchKnowledgeTool
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.document.PdfReader
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.domain.usecase.SearchKnowledgeUseCase
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Минимальное воспроизведение вызова, который на eval-прогоне дважды не уложился в 10-минутный
 * дедлайн сессии LiteRT-LM (вопрос «Что такое мнемоника?»).
 *
 * Здесь нет ни агентского цикла Koog, ни индексации PDF — только один вызов настоящего
 * [LiteRtLmClient] с настоящими дескрипторами инструментов. Замеры скорости
 * (GenerationSpeedProbeTest) говорят, что такой вызов должен занимать ~2 минуты: префилл ~600
 * токенов ≈ 15с плюс генерация до потолка ≈ 1.7 мин. Если здесь снова будет 10 минут — дело не в
 * размере промпта и не в потолке, и станет видно, где именно.
 */
@RunWith(AndroidJUnit4::class)
class SingleCallReproTest {

    @Test
    fun measuresSingleAgentStyleCall() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = DefaultExceptionsResolver()

        val embedder = MultilingualE5Embedder.fromAssets(context)
        val vectorStore = VectorStore(context, dbName = "single_call_repro_${System.currentTimeMillis()}")
        val engine = GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND))
        /*
         * Без cross-encoder'а: тест меряет стоимость ОДНОГО вызова модели, а поиск здесь ни разу
         * не выполняется — хранилище намеренно пустое. Загрузка 571 МБ реранкера в этот замер
         * добавляла бы только конкуренцию за память, то есть портила бы ровно то, что измеряется.
         */
        val repository = RagRepository(embedder, vectorStore, lazyOf(engine), PdfReader(context), reranker = null)
        val tools: List<Tool<*, *>> = listOf(
            SearchKnowledgeTool(SearchKnowledgeUseCase(repository, Dispatchers.Default, resolver)),
            CalculateDoseTool(CalculateDoseUseCase(Dispatchers.Default, resolver))
        )
        val descriptors = tools.map { it.descriptor }

        val prompt = Prompt(
            messages = listOf(
                Message.System(content = AGENT_SYSTEM_PROMPT, metaInfo = RequestMetaInfo.Empty),
                Message.User(content = "Что такое мнемоника?", metaInfo = RequestMetaInfo.Empty)
            ),
            id = "single-call-repro"
        )

        val client = LiteRtLmClient(engine)
        println("========== SINGLE CALL REPRO ==========")
        val startedAt = System.currentTimeMillis()
        val answer = runCatching { client.execute(prompt, gemma4E2B, descriptors) }
        val seconds = (System.currentTimeMillis() - startedAt) / 1000

        answer.onSuccess { message ->
            println("[repro] успех за ${seconds}с, токенов в сессии: ${engine.tokenCount()}")
            println("[repro] ответ: ${message.textContent().take(300)}")
        }
        answer.onFailure { exception ->
            println("[repro] ПАДЕНИЕ за ${seconds}с: ${exception::class.simpleName}: ${exception.message}")
        }
        println("=======================================")

        vectorStore.close()
        engine.close()

        assertTrue(answer.isSuccess, "Один вызов не должен падать: ${answer.exceptionOrNull()?.message}")
    }
}
