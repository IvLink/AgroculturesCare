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
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RerankCandidate
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Вопросы, ответ на которые в bolezni-tomat.pdf заведомо ЕСТЬ: перенесены из minirag.eval.evalCases
 * (тот же документ) плюс те, на которых мы ловили ошибки здесь.
 */
private val positiveQueries = listOf(
    "Какой возбудитель фитофтороза томата?",
    "Какие основные симптомы фитофтороза томата?",
    "Какие повреждения возникают на плодах при фитофторозе?",
    "Какой возбудитель бактериального рака томата?",
    "Чем вызвана фузариозная гниль корневой шейки и корней томата?",
    "Чем можно бороться с настоящей мучнистой росой томата?",
    "Недостаток какого элемента питания вызывает вершинную гниль плодов томата?",
    "Какие грибы вызывают выпревание (черную ножку) сеянцев томата?",
    "Какие симптомы у черной ножки томата?",
    "Что такое антракноз и как с ним бороться?",
    "Что такое склероциальное увядание и как с ним бороться?"
)

/*
 * Запросы, ответа на которые в документе заведомо НЕТ. Перенесены из minirag.eval.negativeEvalQueries,
 * плюс «мнемоника» — единственный по-настоящему внедоменный вопрос из наших замеров.
 */
private val negativeQueries = listOf(
    "мнемоника для запоминания названий вредителей",
    "какая столица Франции",
    "рецепт борща",
    "как установить Kotlin",
    "как настроить домашний роутер"
)

/**
 * Подбирает порог принятия для cross-encoder'а по фактическому разрыву между запросами с
 * известным ответом и заведомо посторонними — портировано из minirag.eval.calibrateThreshold.
 *
 * Значение MiniRag (0.3396) сюда не переносится: там другой эмбеддер (bge-m3 против
 * multilingual-e5-small), другой chunker и другой пул кандидатов, а порог — свойство именно этой
 * связки, а не самой модели.
 *
 * Тест ничего не чинит, он измеряет. Проверяется только то, что разрыв вообще есть: если
 * положительные и отрицательные score пересекаются, никакой порог не спасёт, и это сигнал
 * разбираться с пулом кандидатов, а не подбирать число.
 */
/*
 * Здесь живёт калибровка RELEVANCE_THRESHOLD (0.3026) — она нужна ровно тогда, когда
 * cross-encoder включён, а по умолчанию он выключен (RERANK_MODE=OFF). Под @Probe: работа
 * сохранена и запускается по требованию, но обычный прогон не делает вид, что что-то проверил.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class RerankerCalibrationProbeTest {

    @Test
    fun findsThresholdSeparatingInDomainFromOutOfDomainQueries() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val vectorStore = VectorStore(context, dbName = "calibration_${System.currentTimeMillis()}")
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
        repository.indexDocument(pdfFile.absolutePath)

        /*
         * threshold = 0f: на этом шаге нас интересует не решение accept/reject, а само значение
         * лучшего score — по нему и определяется, где проходит граница.
         */
        fun bestScore(query: String): Float {
            val pool = repository.candidatePool(query)
            if (pool.isEmpty()) return 0f
            return reranker.rerank(
                query = query,
                documents = pool.map { RerankCandidate(id = it.id, text = it.text) },
                threshold = 0f
            ).maxOf { it.normalizedScore }
        }

        println("========== RERANKER CALIBRATION ==========")
        val positives = positiveQueries.map { it to bestScore(it) }
        positives.forEach { (query, score) -> println("POSITIVE %.4f  %s".format(score, query)) }
        val negatives = negativeQueries.map { it to bestScore(it) }
        negatives.forEach { (query, score) -> println("NEGATIVE %.4f  %s".format(score, query)) }

        val minPositive = positives.minOf { it.second }
        val maxNegative = negatives.maxOf { it.second }
        println()
        println("худший положительный: %.4f (%s)".format(minPositive, positives.minBy { it.second }.first))
        println("лучший посторонний:   %.4f (%s)".format(maxNegative, negatives.maxBy { it.second }.first))
        println("рекомендованный RELEVANCE_THRESHOLD = %.4f".format((minPositive + maxNegative) / 2f))
        println("=========================================")

        reranker.close()
        vectorStore.close()

        assertTrue(
            minPositive > maxNegative,
            "положительные и отрицательные score пересекаются (худший положительный $minPositive " +
                "<= лучший посторонний $maxNegative) — порогом это не чинится, нужно разбираться " +
                "с пулом кандидатов"
        )
    }
}
