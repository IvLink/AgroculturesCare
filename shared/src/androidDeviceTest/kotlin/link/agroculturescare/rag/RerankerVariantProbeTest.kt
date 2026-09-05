package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import link.agroculturescare.Probe
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.abs
import kotlin.system.measureTimeMillis
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RELEVANCE_THRESHOLD
import link.agroculturescare.rag.rerank.RerankCandidate
import link.agroculturescare.rag.rerank.RerankResult
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Вопросы разной формы: точечный факт, составной вопрос и запрос вне домена. На всех трёх
 * ранжирование должно совпасть у обоих вариантов модели — иначе int8 экономит место за счёт
 * качества, и это надо увидеть сразу, а не по жалобам на ответы.
 */
private val queries = listOf(
    "Какие симптомы у черной ножки томата?",
    "Какие основные симптомы и меры борьбы с фитофторозом томата?",
    "рецепт борща"
)

/**
 * Сравнивает fp32 и int8 варианты cross-encoder'а на ОДНОМ И ТОМ ЖЕ пуле кандидатов из реального
 * документа: совпадает ли порядок, насколько разъезжаются score и во сколько раз int8 быстрее.
 *
 * Пул берётся настоящий, а не выдуманный: время оценки зависит от длины фрагментов (длинный чанк
 * режется на несколько окон), поэтому замер на коротких текстах не сказал бы ничего о реальной
 * задержке поиска.
 *
 * Тест требует ОБА файла на устройстве (`model.onnx` + `model.onnx_data` и `model_int8.onnx`) —
 * он существует для одного решения: какой вариант оставить.
 */
/*
 * Утверждения здесь настоящие, но запускать тест можно только отдельно и только на просторном
 * стенде: ему нужны ОБА варианта модели — fp32 (2.3 ГБ) и int8 (571 МБ), — которых на устройствах
 * мы не держим. Замерено: на эмуляторе с 10 ГБ проходит, на 5.57 ГБ без свопа процесс убивает
 * lowmemorykiller. Он же добил общий прогон, пока не был вынесен под @Probe.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class RerankerVariantProbeTest {

    @Test
    fun comparesFullPrecisionAndInt8OnTheSameCandidatePool() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val vectorStore = VectorStore(context, dbName = "variants_${System.currentTimeMillis()}")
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

        val pools = queries.associateWith { query ->
            repository.candidatePool(query).map { RerankCandidate(id = it.id, text = it.text) }
        }

        println("========== RERANKER: fp32 ПРОТИВ int8 ==========")

        /*
         * Варианты грузятся по очереди с закрытием предыдущего: держать в памяти сразу и 2.3 ГБ,
         * и 571 МБ поверх уже загруженной Gemma значило бы мерить не модель, а нехватку памяти —
         * ровно на этом мы уже обжигались (см. docs/memory-profiling.md).
         */
        val scores = mutableMapOf<String, Map<String, List<RerankResult>>>()
        listOf("model.onnx" to "fp32", "model_int8.onnx" to "int8").forEach { (fileName, label) ->
            val reranker: BgeReranker
            val loadMs = measureTimeMillis { reranker = BgeReranker.fromFiles(context, modelFileName = fileName) }
            println()
            println("--- $label ($fileName), загрузка ${loadMs}мс ---")

            scores[label] = queries.associateWith { query ->
                val results: List<RerankResult>
                val scoreMs = measureTimeMillis {
                    results = reranker.rerank(query, pools.getValue(query), threshold = 0f)
                }
                println("  \"$query\": кандидатов ${pools.getValue(query).size}, оценка ${scoreMs}мс")
                results
            }
            reranker.close()
        }

        println()
        queries.forEach { query ->
            val fullPrecision = scores.getValue("fp32").getValue(query)
            val int8 = scores.getValue("int8").getValue(query)
            val maxDelta = fullPrecision.zip(int8.sortedBy { result -> fullPrecision.indexOfFirst { it.id == result.id } })
                .maxOfOrNull { (a, b) -> abs(a.normalizedScore - b.normalizedScore) } ?: 0f

            println("ВОПРОС: $query")
            println("  порядок совпадает: ${fullPrecision.map { it.id } == int8.map { it.id }}")
            println("  максимальное расхождение score: %.4f".format(maxDelta))
            fullPrecision.take(3).forEach { result ->
                val other = int8.first { it.id == result.id }
                println(
                    "    id=%d  fp32=%.4f  int8=%.4f".format(result.id, result.normalizedScore, other.normalizedScore)
                )
            }
        }
        println("===============================================")

        vectorStore.close()

        /*
         * Проверяется не побитовое совпадение (квантизация на то и квантизация), а то, что не
         * изменилось РЕШЕНИЕ. Но решение бывает двух видов, и сравнивать их одинаково нельзя.
         *
         * Раньше здесь у всех вопросов сверялся лучший кандидат, и на «рецепте борща» тест упал:
         * fp32 дал лучшему 0.0003, int8 — 0.0006, то есть argmax считался по шуму на пять
         * порядков ниже порога. Ни одно из этих чисел ничего не значит: оба варианта отвергают
         * весь пул. Тест был нестабильным и мог оказаться зелёным случайно — что и произошло,
         * когда по нему выбирался int8.
         */
        queries.forEach { query ->
            val fullPrecision = scores.getValue("fp32").getValue(query)
            val int8 = scores.getValue("int8").getValue(query)
            assertTrue(int8.size == fullPrecision.size, "разное число оценённых кандидатов")
            if (fullPrecision.isEmpty()) return@forEach

            if (fullPrecision.first().normalizedScore >= RELEVANCE_THRESHOLD) {
                // Вопрос по теме: именно лучший кандидат определяет ответ пользователю.
                assertEquals(
                    fullPrecision.first().id,
                    int8.first().id,
                    "int8 выбрал другого лучшего кандидата на вопросе \"$query\""
                )
            } else {
                // Вопрос не по теме: важно не КТО первый, а что первого нет вовсе.
                assertTrue(
                    int8.none { it.normalizedScore >= RELEVANCE_THRESHOLD },
                    "fp32 отверг весь пул на постороннем вопросе \"$query\", а int8 что-то принял: " +
                        int8.filter { it.normalizedScore >= RELEVANCE_THRESHOLD }
                            .joinToString { "id=${it.id} %.4f".format(it.normalizedScore) }
                )
            }
        }
    }
}
