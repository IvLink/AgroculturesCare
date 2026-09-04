package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import link.agroculturescare.document.PdfReader
import link.agroculturescare.document.splitIntoChunks
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Вопросы, на которых в eval-прогоне видна утечка фактов из соседних записей справочника
 * (см. docs/rag-cross-contamination.md).
 */
private val CONTAMINATED_QUERIES = listOf(
    "Какие основные симптомы и меры борьбы с фитофторозом томата?",
    "Что такое антракноз и как с ним бороться?",
    "Что такое склероциальное увядание и как с ним бороться?"
)

/**
 * Замер, а не тест: что реально уезжает в контекст по «испорченным» вопросам — какие записи
 * (title) и с какими дистанциями. Нужен, чтобы выбрать лечение по факту, а не по догадке:
 * если чужие записи стоят заметно дальше своей, хватит отбора по записи; если вперемешку —
 * нужен cross-encoder reranker, как в MiniRAG.
 *
 * Gemma не грузится, только эмбеддер + ObjectBox — прогон занимает пару минут.
 */
@RunWith(AndroidJUnit4::class)
class ContaminationProbeTest {

    @Test
    fun showsWhichEntriesReachTheContext() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val embedder = MultilingualE5Embedder.fromAssets(context)
        val vectorStore = VectorStore(context, dbName = "contamination_probe_${System.currentTimeMillis()}")
        val pdfReader = PdfReader(context)

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        val chunks = splitIntoChunks(pdfReader.readPages(pdfFile))
        chunks.forEach { chunk ->
            val text = chunk.retrievalText()
            vectorStore.put(
                label = text,
                vector = embedder.embedPassage(text),
                page = chunk.page,
                section = chunk.section,
                title = chunk.title
            )
        }

        println("========== CONTAMINATION PROBE ==========")
        CONTAMINATED_QUERIES.forEach { query ->
            println("ВОПРОС: $query")
            vectorStore.findNearest(embedder.embedQuery(query), maxResults = 8)
                .forEachIndexed { index, hit ->
                    println(
                        "  ${index + 1}. %.4f".format(hit.distance) +
                            " | title=${hit.title} | section=${hit.section}"
                    )
                }
            println()
        }
        println("=========================================")

        assertTrue(chunks.isNotEmpty())
        vectorStore.close()
    }
}
