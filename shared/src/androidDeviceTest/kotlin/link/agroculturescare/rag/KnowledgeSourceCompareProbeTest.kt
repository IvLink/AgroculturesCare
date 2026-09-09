package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.system.measureTimeMillis
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.query.QueryBuilder
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Метки, которые придут от детектора (см. DetectorLabelProbeTest), плюс две записи, на которых
 * разбор PDF ошибался: «бурая пятнистость пасленовых» получала чужие симптомы, а «белокрылка»
 * вообще не была записью.
 */
private val QUESTIONS = listOf(
    "фитофтороз",
    "бурая пятнистость пасленовых",
    "мишенеобразная пятнистость",
    "септориозная пятнистость листьев",
    "желтая курчавость листьев томата",
    "вершинная гниль",
    "белокрылка"
)

/**
 * Ставит рядом два индекса одного и того же справочника: собранный разбором PDF и собранный из
 * Markdown. Один и тот же вопрос, один и тот же эмбеддер, одна и та же машина.
 *
 * Зачем. Переход на Markdown позволяет выбросить шесть эвристик и большую часть TextChunker'а, но
 * выбрасывать код на веру нельзя: сначала надо увидеть, что ответы стали лучше, а не просто другие.
 * Печатается, какая запись поднялась первой и какие разделы попали в контекст — именно от этого
 * зависит, о чём напишет модель на шаге 1.
 *
 * Модель здесь не участвует: сравнивается отбор, а не пересказ. Так прогон занимает минуты, а не
 * десятки минут, и разница видна без шума генерации.
 *
 * Утверждений нет намеренно: это сравнительный замер, его результат читают глазами.
 *
 * adb shell "am instrument -w -e class link.agroculturescare.rag.KnowledgeSourceCompareProbeTest \
 *   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner"
 */
@Probe
@RunWith(AndroidJUnit4::class)
class KnowledgeSourceCompareProbeTest {

    @Test
    fun comparesThePdfIndexWithTheMarkdownIndex() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val embedder = MultilingualE5Embedder.fromFiles(context)

        fun copyAsset(name: String): File {
            val file = File(context.cacheDir, name)
            context.assets.open(name).use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            return file
        }

        val stores = mutableListOf<VectorStore>()
        fun indexed(asset: String): Pair<RagRepository, Long> {
            val store = VectorStore(context, dbName = "compare_${asset.substringAfterLast('.')}_${System.currentTimeMillis()}")
            stores += store
            val repository = RagRepository(
                embedder = embedder,
                vectorStore = store,
                llm = lazy { GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND)) },
                pdfReader = PdfReader(context),
                reranker = null
            )
            val millis = measureTimeMillis { repository.indexDocument(copyAsset(asset).absolutePath) }
            return repository to millis
        }

        println("========== ИСТОЧНИК ЗНАНИЙ: PDF ПРОТИВ MARKDOWN ==========")
        val (fromPdf, pdfMillis) = indexed("bolezni-tomat.pdf")
        println("PDF:      ${stores[0].count()} чанков, индексация ${pdfMillis / 1000} с")
        val (fromMarkdown, markdownMillis) = indexed("bolezni-tomat.md")
        println("Markdown: ${stores[1].count()} чанков, индексация ${markdownMillis / 1000} с")

        for (question in QUESTIONS) {
            val query = QueryBuilder.diagnosisQuery(question)
            println("\n--- «$question»")
            for ((name, repository) in listOf("PDF     " to fromPdf, "Markdown" to fromMarkdown)) {
                val found = repository.search(query, maxResults = 8)
                val entries = found.mapNotNull { it.title }.distinct()
                println("  $name  запись: ${entries.firstOrNull() ?: "<без названия>"}")
                println("            разделы: ${found.map { it.section ?: "—" }}")
                if (entries.size > 1) println("            ЧУЖИЕ записи в выдаче: ${entries.drop(1)}")
                val query2 = QueryBuilder.productQuery(question, found)
                println("            запрос шага 2: ${query2 ?: "<препаратов не существует>"}")
            }
        }
        println("\n==========================================================")

        stores.forEach { it.close() }
    }
}
