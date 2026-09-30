package link.agroculturescare.rag.rerank

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import kotlin.math.exp
import link.agroculturescare.embeddings.UnigramTokenizer

/*
 * Значения перенесены из minirag.config.AppConfig без изменений.
 */
private const val RERANK_MAX_TOKENS = 512
private const val CHUNK_SIZE = 2500
private const val OVERLAP = 300
private const val MIN_RERANK_WINDOW_SIZE = 500
private const val MIN_RERANK_OVERLAP = 100

/*
 * Сколько (query, window) пар уходит в ONNX за один forward pass. В MiniRAG отдельный inference
 * на каждое окно был основным источником задержки, батчинг это устранил, не меняя ранжирование.
 */
private const val ONNX_BATCH_SIZE = 32

/** Каталог в filesDir, куда кладут файлы модели (см. README) — общий для загрузки и для проверки. */
const val RERANKER_DIRECTORY = "reranker"

/** int8-сборка: 571 МБ одним файлом против 2.3 ГБ в двух у fp32, при том же выборе лучшего кандидата. */
const val DEFAULT_MODEL_FILE_NAME = "model_int8.onnx"

/**
 * Cross-encoder переоценка кандидатов (bge-reranker-v2-m3), портирована из
 * minirag.reranker.BgeReranker.
 *
 * Отличие от векторного поиска: модель видит запрос и документ ОДНОВРЕМЕННО и оценивает именно их
 * соответствие, а не близость двух независимо посчитанных векторов. Это то, чего не могут ни
 * эмбеддинг, ни BM25, и именно на этом в MiniRAG держится решение «релевантно / нет».
 *
 * Инференс идёт на входах input_ids и attention_mask — token_type_ids модель не принимает
 * (`type_vocab_size: 1` в её config.json, все части шаблона пары имеют type_id = 0).
 */
class BgeReranker(
    private val session: OrtSession,
    private val tokenizer: UnigramTokenizer,
    private val environment: OrtEnvironment = OrtEnvironment.getEnvironment()
) : AutoCloseable {

    /**
     * Оценивает кандидатов и помечает принятых по [threshold].
     *
     * Score документа — МАКСИМУМ по его окнам: если релевантен хоть один фрагмент длинного
     * документа, документ релевантен.
     */
    fun rerank(
        query: String,
        documents: List<RerankCandidate>,
        threshold: Float
    ): List<RerankResult> {
        if (documents.isEmpty()) return emptyList()

        data class WindowJob(val candidateIndex: Int, val text: String)

        val jobs = mutableListOf<WindowJob>()
        documents.forEachIndexed { candidateIndex, candidate ->
            collectWindows(query, candidate.text).forEach { window ->
                jobs += WindowJob(candidateIndex, window)
            }
        }

        val bestRawScore = FloatArray(documents.size) { Float.NEGATIVE_INFINITY }

        jobs.chunked(ONNX_BATCH_SIZE).forEach { batch ->
            val rawScores = scoreBatch(batch.map { query to it.text })
            batch.forEachIndexed { index, job ->
                if (rawScores[index] > bestRawScore[job.candidateIndex]) {
                    bestRawScore[job.candidateIndex] = rawScores[index]
                }
            }
        }

        return documents
            .mapIndexed { index, candidate ->
                val rawScore = bestRawScore[index]
                val normalizedScore = sigmoid(rawScore)
                RerankResult(
                    id = candidate.id,
                    rawScore = rawScore,
                    normalizedScore = normalizedScore,
                    accepted = normalizedScore >= threshold
                )
            }
            .sortedByDescending { it.rawScore }
    }

    /**
     * Режет документ на окна, помещающиеся в лимит модели.
     *
     * Если пара (запрос, документ) влезает целиком — одно окно на весь документ; токенизация тут
     * нужна только чтобы измерить длину, инференса на этом шаге нет.
     */
    private fun collectWindows(query: String, document: String): List<String> {
        if (tokenizer.encodePair(query, document).size <= RERANK_MAX_TOKENS) {
            return listOf(document)
        }

        val windowSizeChars = maxOf(CHUNK_SIZE / 2, MIN_RERANK_WINDOW_SIZE)
        val overlapChars = maxOf(OVERLAP / 2, MIN_RERANK_OVERLAP)
        val windows = mutableListOf<String>()
        var start = 0

        while (start < document.length) {
            val end = minOf(start + windowSizeChars, document.length)
            var window = document.substring(start, end).trim()

            while (tokenizer.encodePair(query, window).size > RERANK_MAX_TOKENS) {
                val shorter = maxOf(1, (window.length * 0.8).toInt())
                window = window.substring(0, shorter).trim()
            }

            windows += window
            if (end == document.length) break
            start = maxOf(start + 1, end - overlapChars)
        }

        return windows
    }

    /**
     * Один forward pass на весь батч. Все последовательности выравниваются padding'ом до самой
     * длинной в батче, а attention_mask помечает, что padding считать не нужно.
     */
    private fun scoreBatch(pairs: List<Pair<String, String>>): FloatArray {
        if (pairs.isEmpty()) return FloatArray(0)

        val encoded = pairs.map { (query, document) -> tokenizer.encodePair(query, document) }
        val width = encoded.maxOf { it.size }
        val padId = tokenizer.padTokenId().toLong()

        val inputIds = Array(encoded.size) { row ->
            LongArray(width) { column -> encoded[row].getOrNull(column)?.toLong() ?: padId }
        }
        val attentionMask = Array(encoded.size) { row ->
            LongArray(width) { column -> if (column < encoded[row].size) 1L else 0L }
        }

        OnnxTensor.createTensor(environment, inputIds).use { idsTensor ->
            OnnxTensor.createTensor(environment, attentionMask).use { maskTensor ->
                val inputs = mapOf("input_ids" to idsTensor, "attention_mask" to maskTensor)
                session.run(inputs).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val logits = result[0].value as Array<FloatArray>
                    return FloatArray(encoded.size) { logits[it][0] }
                }
            }
        }
    }

    override fun close() = session.close()

    companion object {
        /**
         * Модель лежит в filesDir, а не в assets: даже int8-вариант это 571 МБ, а fp32 — 2.3 ГБ.
         *
         * По умолчанию берётся `model_int8.onnx` — один самодостаточный файл. У fp32-варианта
         * (`model.onnx`) веса вынесены в отдельный `model.onnx_data`, и переименовывать их
         * НЕЛЬЗЯ: ссылка на файл данных записана внутрь `model.onnx`, ONNX Runtime ищет его рядом
         * по этому имени. Параметр [modelFileName] остался от сравнения двух вариантов на одном
         * устройстве; сравнение проведено (int8 выбирает того же лучшего кандидата, см.
         * docs/rag-cross-contamination.md), и fp32 больше никуда не подставляется.
         *
         * Токенизатор берётся тот же, что у эмбеддера, а не отдельным файлом: словари
         * multilingual-e5-small и bge-reranker-v2-m3 совпадают побайтово (250002 токена,
         * одинаковая precompiled_charsmap и один и тот же post_processor для пар) — проверено
         * сравнением tokenizer.json обеих моделей и сверкой готовых id, см.
         * RerankerTokenizerFidelityTest. Это экономит 17 МБ в APK.
         */
        fun fromFiles(
            context: Context,
            directoryName: String = RERANKER_DIRECTORY,
            modelFileName: String = DEFAULT_MODEL_FILE_NAME,
            tokenizerAsset: String = "tokenizer.json"
        ): BgeReranker {
            val modelFile = File(File(context.filesDir, directoryName), modelFileName)
            check(modelFile.exists()) { "Нет модели reranker'а: ${modelFile.absolutePath} — см. README" }

            val tokenizerJson = context.assets.open(tokenizerAsset).use { it.reader().readText() }
            val environment = OrtEnvironment.getEnvironment()
            val session = environment.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
            return BgeReranker(session, UnigramTokenizer.fromTokenizerJson(tokenizerJson), environment)
        }
    }
}

private fun sigmoid(value: Float): Float = when {
    value >= 0f -> (1.0 / (1.0 + exp(-value.toDouble()))).toFloat()
    else -> {
        val e = exp(value.toDouble())
        (e / (1.0 + e)).toFloat()
    }
}
