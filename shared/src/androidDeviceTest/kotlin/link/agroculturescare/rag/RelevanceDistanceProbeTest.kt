package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import link.agroculturescare.document.PdfReader
import link.agroculturescare.document.splitIntoChunks
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.retrieval.gateRelevant
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.vectorstore.model.ScoredEmbedding
import org.junit.Test
import org.junit.runner.RunWith

private data class ProbeQuery(val expectation: String, val text: String)

/*
 * Свои — заведомо есть в bolezni-tomat.pdf. Чужие — из категории "вне домена" в
 * docs/eval-questions.md плюс явно бытовой запрос как нижняя граница.
 */
private val PROBE_QUERIES = listOf(
    ProbeQuery("свой", "Какой возбудитель фитофтороза томата?"),
    ProbeQuery("свой", "Какие основные симптомы и меры борьбы с фитофторозом томата?"),
    ProbeQuery("свой", "У томата крапчатость листьев, чем лечить?"),
    ProbeQuery("свой", "Почему у томата черная ножка?"),
    ProbeQuery("чужой?", "Что такое склероциальное увядание и как с ним бороться?"),
    ProbeQuery("чужой?", "Что такое антракноз и как с ним бороться?"),
    ProbeQuery("чужой", "Что такое мнемоника?"),
    ProbeQuery("чужой", "Рецепт борща с говядиной и свёклой"),
    ProbeQuery("чужой", "Как настроить роутер и пробросить порты?")
)

/**
 * Замер, а не тест качества: печатает реальные расстояния ObjectBox (COSINE) до ближайших
 * чанков для «своих» и «чужих» запросов. Нужен, чтобы порог relevance gate
 * (см. RagRepository) был получен из данных, а не выдуман — ровно как threshold в MiniRAG
 * калибруется RerankerCalibration, а не ставится «на глаз».
 *
 * Gemma здесь не грузится вообще (только эмбеддер + ObjectBox), поэтому прогон занимает минуты.
 */
@RunWith(AndroidJUnit4::class)
class RelevanceDistanceProbeTest {

    @Test
    fun measuresNearestDistancesForInDomainAndOutOfDomainQueries() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val embedder = MultilingualE5Embedder.fromAssets(context)
        val vectorStore = VectorStore(context, dbName = "relevance_probe_${System.currentTimeMillis()}")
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
        println("[probe] проиндексировано чанков: ${chunks.size}")

        println("========== RELEVANCE DISTANCE PROBE ==========")
        PROBE_QUERIES.forEach { probe ->
            val hits = vectorStore.findNearest(embedder.embedQuery(probe.text), maxResults = 3)
            val best = hits.firstOrNull()
            println(
                "[${probe.expectation}] ${probe.text}\n" +
                    "    лучшая дистанция: ${best?.distance}\n" +
                    "    title: ${best?.title}\n" +
                    "    все три: ${hits.joinToString(", ") { "%.4f".format(it.distance) }}"
            )
        }
        println("==============================================")

        assertTrue(chunks.isNotEmpty(), "Ожидали, что PDF разобрался на чанки")

        /*
         * Тот же замер, но уже как проверка: порог должен пропускать темы документа и отсекать
         * посторонний запрос на реальных данных, а не только на синтетике host-тестов.
         */
        val inDomain = gateRelevant(
            vectorStore.findNearest(embedder.embedQuery("Какой возбудитель фитофтороза томата?"), 8).toDocuments()
        )
        assertTrue(
            inDomain.any { it.title?.contains("итофтороз", ignoreCase = true) == true },
            "Порог не должен отсекать тему документа, получили: ${inDomain.map { it.title to it.distance }}"
        )

        val outOfDomain = gateRelevant(
            vectorStore.findNearest(embedder.embedQuery("Что такое мнемоника?"), 8).toDocuments()
        )
        assertTrue(
            outOfDomain.isEmpty(),
            "Ожидали, что посторонний запрос не пройдёт порог, получили: " +
                "${outOfDomain.map { it.title to it.distance }}"
        )

        vectorStore.close()
    }
}

private fun List<ScoredEmbedding>.toDocuments(): List<RetrievedDocument> = map {
    RetrievedDocument(
        text = it.text,
        distance = it.distance,
        page = it.page,
        section = it.section,
        title = it.title
    )
}
