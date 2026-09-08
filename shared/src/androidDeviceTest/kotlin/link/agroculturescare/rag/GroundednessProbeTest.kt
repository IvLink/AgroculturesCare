package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.RERANK_MODE
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RerankAvailability
import link.agroculturescare.rag.rerank.RerankMode
import link.agroculturescare.rag.retrieval.buildContext
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Изолирует источник ошибки: пайплайн или синтез модели.
 *
 * Агентского цикла здесь нет — только один вызов LLM с уже отобранным контекстом. Печатается и
 * контекст, и ответ, поэтому видно прямо: если в ответе есть факт, которого нет в контексте, его
 * добавила модель, а не поиск.
 *
 * Повод: на вопрос про чёрную ножку агент приписал ей симптомы вершинной гнили, хотя запись
 * «Выпревание» в индексе чистая и поиск возвращает именно её (см. docs/rag-cross-contamination.md).
 */
/*
 * Грузит Gemma ради одного ответа и ничего не утверждает. Нужен, когда надо понять, кто соврал — поиск или модель.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class GroundednessProbeTest {

    @Test
    fun showsWhetherAnswerStaysWithinRetrievedContext() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        /*
         * Режим — тот же, что у приложения (RERANK_MODE из local.properties). Раньше проба
         * жёстко включала cross-encoder и потому показывала конфигурацию, которая в сборку
         * уже не идёт: по умолчанию он выключен.
         */
        val availability = RerankAvailability(context, RerankMode.valueOf(RERANK_MODE))

        val vectorStore = VectorStore(context, dbName = "groundedness_probe_${System.currentTimeMillis()}")
        /*
         * Движок и cross-encoder держим в переменных, чтобы их можно было ЗАКРЫТЬ. Раньше оба
         * создавались прямо в конструкторе и утекали: 2.6 ГБ Gemma плюс 571 МБ reranker'а
         * оставались в процессе до его конца, и на общем прогоне instrumentation-тестов процесс
         * убивал lowmemorykiller («to free 6426200kB rss»), унося с собой все следующие тесты.
         */
        val llm = lazy { GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND)) }
        val reranker = if (availability.isEnabled) BgeReranker.fromFiles(context) else null
        val repository = RagRepository(
            embedder = MultilingualE5Embedder.fromFiles(context),
            vectorStore = vectorStore,
            llm = llm,
            pdfReader = PdfReader(context),
            reranker = reranker
        )

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        repository.indexDocument(pdfFile.absolutePath)

        val query = "Какие симптомы у черной ножки томата?"

        println("========== GROUNDEDNESS PROBE ==========")
        println("cross-encoder: ${availability.explain()}")
        println("ВОПРОС: $query")
        println()
        println("--- КОНТЕКСТ, отданный модели ---")
        println(buildContext(repository.search(query, maxResults = 5)))
        println()
        println("--- ОТВЕТ модели ---")
        println(repository.answer(query, maxResults = 5).text)
        println("========================================")

        reranker?.close()
        if (llm.isInitialized()) llm.value.close()
        vectorStore.close()

        assertTrue(true)
    }
}
