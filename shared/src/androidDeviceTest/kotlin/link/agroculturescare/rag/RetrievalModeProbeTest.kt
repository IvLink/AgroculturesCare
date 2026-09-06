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
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RerankAvailability
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Вопросы подобраны так, чтобы было видно и цену, и пользу: точечный факт, вопрос про болезнь,
 * которую находит только BM25, составной вопрос и заведомо посторонний запрос.
 */
private val queries = listOf(
    "Какой возбудитель фитофтороза томата?",
    "Какие симптомы у черной ножки томата?",
    "Какие основные симптомы и меры борьбы с фитофторозом томата?",
    "рецепт борща"
)

/**
 * Показывает, что теряется и что выигрывается при выключенном cross-encoder'е — режиме, который
 * теперь стоит по умолчанию на устройствах вроде POCO F3.
 *
 * Это единственный способ обсуждать «точность добираем фильтрами» предметно: обе выдачи печатаются
 * рядом, на одних и тех же вопросах и одном и том же индексе.
 *
 * Требует файла модели на устройстве; без него сравнивать не с чем и тест честно падает, а не
 * делает вид, что проверил.
 */
/*
 * Утверждения нет, а цена есть: 571 МБ cross-encoder'а и ~157 с. На устройстве с 6 ГБ этого
 * хватало, чтобы добить общий прогон после четырнадцати предыдущих тестов. Нужен, когда надо
 * увидеть обе конфигурации отбора рядом на одном индексе, — но по требованию, а не всегда.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class RetrievalModeProbeTest {

    @Test
    fun comparesSearchWithAndWithoutCrossEncoder() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val availability = RerankAvailability(context)
        println("========== РЕЖИМЫ ОТБОРА ==========")
        println("решение по умолчанию на этом устройстве: ${availability.explain()}")

        val vectorStore = VectorStore(context, dbName = "modes_${System.currentTimeMillis()}")
        val embedder = MultilingualE5Embedder.fromAssets(context)
        val reranker = BgeReranker.fromFiles(context)

        fun repository(withReranker: Boolean) = RagRepository(
            embedder = embedder,
            vectorStore = vectorStore,
            llm = lazy { GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND)) },
            pdfReader = PdfReader(context),
            reranker = if (withReranker) reranker else null
        )

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        repository(withReranker = false).indexDocument(pdfFile.absolutePath)

        fun report(label: String, withReranker: Boolean, query: String): List<RetrievedDocument> {
            val found: List<RetrievedDocument>
            val elapsed = measureTimeMillis { found = repository(withReranker).search(query, maxResults = 6) }
            println("  $label (${elapsed}мс): ${found.size} фрагментов")
            found.forEach { document ->
                println("    %.4f  title=%s | section=%s".format(document.relevance, document.title, document.section))
            }
            return found
        }

        queries.forEach { query ->
            println()
            println("ВОПРОС: $query")
            val withoutReranker = report("БЕЗ cross-encoder'а", withReranker = false, query = query)
            val withReranker = report("С cross-encoder'ом ", withReranker = true, query = query)

            /*
             * Главный интерес — не совпадение списков, а различаются ли НАБОРЫ записей: смешивание
             * болезней в контексте это и есть та ошибка, ради которой всё затевалось.
             */
            println(
                "  записи без cross-encoder'а: ${withoutReranker.mapNotNull { it.title }.distinct()}"
            )
            println(
                "  записи с cross-encoder'ом:  ${withReranker.mapNotNull { it.title }.distinct()}"
            )
        }
        println("===================================")

        reranker.close()
        vectorStore.close()
        assertTrue(true)
    }
}
