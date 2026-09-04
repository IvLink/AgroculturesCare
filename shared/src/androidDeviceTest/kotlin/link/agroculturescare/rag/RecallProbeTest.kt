package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import link.agroculturescare.document.PdfReader
import link.agroculturescare.document.splitIntoChunks
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.rag.retrieval.LexicalDocument
import link.agroculturescare.rag.retrieval.LexicalRetriever
import link.agroculturescare.rag.retrieval.tokenize
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Замер recall на вопросе, который остаётся сломанным после починки cross-contamination
 * («Почему у томата черная ножка...»): нужный текст в документе есть, но попадает ли он в выдачу?
 *
 * Печатает: где в документе встречается искомый термин и на каком месте dense-поиск ставит эти
 * фрагменты. Это отвечает на вопрос, нужен ли лексический поиск (BM25) — он как раз силён на
 * точном совпадении термина, которое эмбеддинг «смазывает».
 */
@RunWith(AndroidJUnit4::class)
class RecallProbeTest {

    @Test
    fun showsWhereExactTermRanksInDenseSearch() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val embedder = MultilingualE5Embedder.fromAssets(context)
        val vectorStore = VectorStore(context, dbName = "recall_probe_${System.currentTimeMillis()}")

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        val chunks = splitIntoChunks(PdfReader(context).readPages(pdfFile))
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

        println("========== RECALL PROBE ==========")

        val matching = chunks.filter { it.text.contains("ножк", ignoreCase = true) }
        println("чанков с термином 'ножк': ${matching.size}")
        matching.forEach { chunk ->
            println("  title=${chunk.title} | section=${chunk.section} | page=${chunk.page}")
            println("    ${chunk.text.replace("\n", " / ").take(180)}")
        }

        println()
        val query = "Почему у томата черная ножка, как и чем устранить, какие затраты?"
        println("ВОПРОС: $query")
        vectorStore.findNearest(embedder.embedQuery(query), maxResults = 15)
            .forEachIndexed { index, hit ->
                val hasTerm = if (hit.text.contains("ножк", ignoreCase = true)) "  <-- ТЕРМИН ЗДЕСЬ" else ""
                println("  ${index + 1}. %.4f".format(hit.distance) + " | title=${hit.title}$hasTerm")
            }

        println()
        println("-- тот же вопрос, но коротким термином --")
        vectorStore.findNearest(embedder.embedQuery("черная ножка томата"), maxResults = 8)
            .forEachIndexed { index, hit ->
                val hasTerm = if (hit.text.contains("ножк", ignoreCase = true)) "  <-- ТЕРМИН ЗДЕСЬ" else ""
                println("  ${index + 1}. %.4f".format(hit.distance) + " | title=${hit.title}$hasTerm")
            }
        println()
        println("-- что находит BM25 на том же корпусе --")
        val lexical = LexicalRetriever(
            vectorStore.all().map { LexicalDocument(id = it.id, text = it.text) }
        )
        val corpus = vectorStore.all().associateBy { it.id }
        listOf(
            "Какие симптомы у черной ножки томата?",
            "черная ножка томата симптомы меры борьбы",
            "черная ножка томата"
        ).forEach { lexicalQuery ->
            println("  запрос: '$lexicalQuery' | токены: ${tokenize(lexicalQuery)}")
            lexical.search(lexicalQuery, topN = 5).forEachIndexed { index, hit ->
                val record = corpus[hit.id]
                println("    ${index + 1}. score=%.3f".format(hit.score) + " | title=${record?.title}")
            }
        }
        println("==================================")

        assertTrue(chunks.isNotEmpty())
        vectorStore.close()
    }
}
