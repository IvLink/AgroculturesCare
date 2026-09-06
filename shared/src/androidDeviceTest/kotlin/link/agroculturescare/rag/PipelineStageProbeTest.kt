package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.system.measureTimeMillis
import kotlin.test.assertTrue
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RerankCandidate
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Составные вопросы («симптомы И меры борьбы») здесь не случайны: именно на них в MiniRag пул
 * кандидатов систематически съезжал в один раздел документа, из-за чего там появилась
 * декомпозиция запроса. Нужна ли она нам — вопрос замера, а не переноса по инерции: у нас другой
 * эмбеддер и в пуле есть BM25.
 */
private val queries = listOf(
    "Какие основные симптомы и меры борьбы с фитофторозом томата?",
    "Почему у томата черная ножка, как и чем устранить?",
    "Какие симптомы у черной ножки томата?",
    "рецепт борща"
)

/**
 * Показывает, что происходит с запросом на КАЖДОЙ стадии пайплайна: пул кандидатов -> оценки
 * cross-encoder'а -> что прошло порог -> что осталось после лимита на раздел.
 *
 * Заменяет догадки о том, «где теряется» нужный фрагмент: если он не появился в пуле, виноват
 * recall (и тогда помогает декомпозиция или более широкий top-N), а если появился и был отвергнут
 * — виноват порог или сам reranker. Это разные починки, и различить их можно только так.
 */
/*
 * 288 секунд на прогон, а утверждения нет вовсе — в общем наборе это чистая трата. Нужен, когда надо различить «фрагмент не попал в пул» и «попал, но был отвергнут»: это разные починки.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class PipelineStageProbeTest {

    @Test
    fun showsWhatEachStageDoesToTheQuery() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val vectorStore = VectorStore(context, dbName = "stages_${System.currentTimeMillis()}")
        val reranker = BgeReranker.fromFiles(context)
        val repository = RagRepository(
            embedder = MultilingualE5Embedder.fromAssets(context),
            vectorStore = vectorStore,
            llm = lazy { GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND)) },
            pdfReader = PdfReader(context),
            reranker = reranker
        )

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        val indexMs = measureTimeMillis { repository.indexDocument(pdfFile.absolutePath) }

        println("========== PIPELINE STAGES ==========")
        println("индексация документа: ${indexMs}мс")

        queries.forEach { query ->
            println()
            println("ВОПРОС: $query")

            val pool = repository.candidatePool(query)
            println("  1. пул кандидатов: ${pool.size}")
            pool.forEach { candidate ->
                println("     [${candidate.id}] title=${candidate.title} | section=${candidate.section}")
            }

            val scored = reranker.rerank(
                query = query,
                documents = pool.map { RerankCandidate(id = it.id, text = it.text) },
                threshold = 0f
            )
            val poolById = pool.associateBy { it.id }
            println("  2. оценки cross-encoder'а:")
            scored.forEach { result ->
                val candidate = poolById[result.id]
                println(
                    "     %.4f  title=%s | section=%s"
                        .format(result.normalizedScore, candidate?.title, candidate?.section)
                )
            }

            val selected: List<link.agroculturescare.rag.model.RetrievedDocument>
            val searchMs = measureTimeMillis { selected = repository.search(query, maxResults = 6) }
            println("  3. итог после порога и лимита на раздел (${searchMs}мс): ${selected.size}")
            selected.forEach { document ->
                println(
                    "     %.4f  title=%s | section=%s"
                        .format(document.relevance, document.title, document.section)
                )
            }
        }
        println("=====================================")

        reranker.close()
        vectorStore.close()
        assertTrue(true)
    }
}
