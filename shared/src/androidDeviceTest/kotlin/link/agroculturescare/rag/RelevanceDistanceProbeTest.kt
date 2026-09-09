package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.query.QueryBuilder
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.retrieval.RELEVANCE_MAX_DISTANCE
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/* Метки, которые реально приходят в шаг 1: болезни из справочника и вредители-переносчики. */
private val IN_DOMAIN = listOf(
    "фитофтороз",
    "вершинная гниль",
    "черная ножка",
    "желтая курчавость листьев томата",
    "бурая пятнистость пасленовых",
    "мишенеобразная пятнистость",
    "септориозная пятнистость листьев",
    "мозаика томата",
    "белокрылка",
    "тля",
    "трипс",
    "цикадка"
)

/* Заведомо посторонние вопросы: на них поиск обязан отвечать пустотой, а не случайной болезнью. */
private val OFF_DOMAIN = listOf(
    "рецепт борща",
    "как настроить роутер",
    "мнемоника для запоминания цветов радуги",
    "какой сегодня курс доллара",
    "как поменять масло в двигателе"
)

/**
 * Перемеряет порог [RELEVANCE_MAX_DISTANCE] на текущем корпусе.
 *
 * Порог решает, относится ли вопрос к справочнику вообще: если лучшая dense-дистанция хуже него,
 * поиск честно возвращает пустоту. Значение не назначается, а берётся из зазора между двумя
 * замеренными группами — своими вопросами и посторонними.
 *
 * Перемерять обязательно при смене корпуса или эмбеддера, и это не формальность: порог 0.15,
 * откалиброванный на индексе из PDF, на индексе из Markdown отрезал законный вопрос «трипс» с
 * дистанцией 0.1540 — шаг 1 отвечал пустотой.
 *
 * Утверждений нет намеренно: это калибровка, её результат читают глазами и переносят в константу.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class RelevanceDistanceProbeTest {

    @Test
    fun measuresTheGapBetweenOwnAndForeignQuestions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val asset = File(context.cacheDir, "bolezni-tomat.md")
        context.assets.open("bolezni-tomat.md").use { input ->
            asset.outputStream().use { output -> input.copyTo(output) }
        }

        val store = VectorStore(context, dbName = "distance_${System.currentTimeMillis()}")
        val embedder = MultilingualE5Embedder.fromFiles(context)
        RagRepository(
            embedder = embedder,
            vectorStore = store,
            llm = lazy { GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND)) },
            pdfReader = PdfReader(context),
            reranker = null
        ).indexDocument(asset.absolutePath)

        val corpus = store.all().associateBy { it.id }
        fun best(text: String): Pair<Double, String> {
            val hit = store.findNearest(embedder.embedQuery(text), 1).first()
            return hit.distance to (corpus[hit.id]?.title ?: "<без названия>")
        }

        println("========== КАЛИБРОВКА ПОРОГА ==========")
        println("действующий порог: $RELEVANCE_MAX_DISTANCE")

        println("\n--- СВОИ ВОПРОСЫ (метка + шаблон шага 1)")
        val own = IN_DOMAIN.map { label ->
            val (distance, title) = best(QueryBuilder.diagnosisQuery(label))
            println("   %.4f  «%s» -> %s".format(distance, label, title))
            distance
        }

        println("\n--- ПОСТОРОННИЕ ВОПРОСЫ")
        val foreign = OFF_DOMAIN.map { question ->
            val (distance, title) = best(question)
            println("   %.4f  «%s» -> %s".format(distance, question, title))
            distance
        }

        println("\n--- ЗАЗОР")
        println("   худшая своя:        %.4f".format(own.max()))
        println("   лучшая посторонняя: %.4f".format(foreign.min()))
        println("   зазор: %.4f".format(foreign.min() - own.max()))
        println("=======================================")

        store.close()
    }
}
