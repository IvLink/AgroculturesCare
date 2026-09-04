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
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверка гибридного поиска на уровне репозитория, без агента: BM25 на этом корпусе находит
 * запись про «черную ножку» уверенно (см. RecallProbeTest), и здесь видно, доезжает ли она через
 * слияние, отбор записей и лимит на раздел до итоговой выдачи.
 */
@RunWith(AndroidJUnit4::class)
class HybridSearchProbeTest {

    @Test
    fun showsWhatRepositoryReturnsForExactTermQuery() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val vectorStore = VectorStore(context, dbName = "hybrid_probe_${System.currentTimeMillis()}")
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

        println("========== HYBRID SEARCH PROBE ==========")
        listOf(
            "черная ножка томата симптомы меры борьбы",
            "Почему у томата черная ножка, как и чем устранить, какие затраты?",
            "Какой возбудитель фитофтороза томата?"
        ).forEach { query ->
            println("ВОПРОС: $query")
            repository.search(query, maxResults = 5).forEachIndexed { index, document ->
                println("  ${index + 1}. %.4f".format(document.relevance) + " | title=${document.title} | section=${document.section}")
            }
            println()
        }
        println("=========================================")

        assertTrue(true)
        vectorStore.close()
    }
}
