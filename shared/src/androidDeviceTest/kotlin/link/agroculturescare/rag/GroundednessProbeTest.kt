package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.rerank.BgeReranker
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
@RunWith(AndroidJUnit4::class)
class GroundednessProbeTest {

    @Test
    fun showsWhetherAnswerStaysWithinRetrievedContext() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val vectorStore = VectorStore(context, dbName = "groundedness_probe_${System.currentTimeMillis()}")
        val repository = RagRepository(
            embedder = MultilingualE5Embedder.fromAssets(context),
            vectorStore = vectorStore,
            llm = lazy { GemmaEngine.fromFile(context) },
            pdfReader = PdfReader(context),
            reranker = BgeReranker.fromFiles(context)
        )

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        repository.indexDocument(pdfFile.absolutePath)

        val query = "Какие симптомы у черной ножки томата?"

        println("========== GROUNDEDNESS PROBE ==========")
        println("ВОПРОС: $query")
        println()
        println("--- КОНТЕКСТ, отданный модели ---")
        println(buildContext(repository.search(query, maxResults = 5)))
        println()
        println("--- ОТВЕТ модели ---")
        println(repository.answer(query, maxResults = 5))
        println("========================================")

        assertTrue(true)
        vectorStore.close()
    }
}
