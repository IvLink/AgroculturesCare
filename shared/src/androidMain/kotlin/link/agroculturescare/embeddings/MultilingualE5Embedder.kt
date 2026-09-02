package link.agroculturescare.embeddings

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlin.math.sqrt

/**
 * Sentence-embedding поверх intfloat/multilingual-e5-small: токенизация (Unigram/SentencePiece,
 * см. UnigramTokenizer) -> инференс -> mean pooling по attention_mask -> L2-нормализация.
 * Модель отдаёт эмбеддинг на токен (last_hidden_state), а не готовый sentence-эмбеддинг —
 * pooling обязателен (та же схема, что была у MiniLM).
 *
 * Заменяет all-MiniLM-L6-v2 (см. project_rag_knowledge_source в памяти): у MiniLM в словаре
 * токенизатора не было ни одного кириллического токена, поэтому семантический поиск по русским
 * документам не работал (весь текст токенизировался в [UNK]). multilingual-e5-small покрывает
 * 100+ языков, включая русский (31.6К кириллических токенов в словаре).
 *
 * E5-модели требуют разных префиксов для текста, который индексируется (passage:), и для
 * текста запроса (query:) — без них retrieval заметно хуже, это документированное требование
 * модели, а не деталь нашей реализации.
 */
class MultilingualE5Embedder(
    private val session: OrtSession,
    private val tokenizer: UnigramTokenizer,
    private val environment: OrtEnvironment = OrtEnvironment.getEnvironment()
) {
    init {
        // multilingual-e5-small использует XLM-R-совместимый Unigram-токенизатор, но под капотом
        // это BERT-архитектура с token_type_embeddings (модель дистиллирована из
        // microsoft/Multilingual-MiniLM-L12-H384) — token_type_ids обязателен, ONNX-граф падает
        // без него ("Missing Input: token_type_ids" на Gather-узле embeddings).
        val expectedInputs = setOf("input_ids", "attention_mask", "token_type_ids")
        check(session.inputNames.containsAll(expectedInputs)) {
            "Модель ожидает входы ${session.inputNames}, а не $expectedInputs — проверь экспорт ONNX"
        }
    }

    fun embedQuery(text: String): FloatArray = embed("query: $text")

    fun embedPassage(text: String): FloatArray = embed("passage: $text")

    private fun embed(prefixedText: String): FloatArray {
        val encoding = tokenizer.encode(prefixedText)

        OnnxTensor.createTensor(environment, arrayOf(encoding.inputIds)).use { inputIds ->
            OnnxTensor.createTensor(environment, arrayOf(encoding.attentionMask)).use { attentionMask ->
                OnnxTensor.createTensor(environment, arrayOf(encoding.tokenTypeIds)).use { tokenTypeIds ->
                    val inputs = mapOf(
                        "input_ids" to inputIds,
                        "attention_mask" to attentionMask,
                        "token_type_ids" to tokenTypeIds
                    )
                    session.run(inputs).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        val tokenEmbeddings = result[0].value as Array<Array<FloatArray>>
                        return meanPool(tokenEmbeddings[0], encoding.attentionMask)
                    }
                }
            }
        }
    }

    private fun meanPool(tokenEmbeddings: Array<FloatArray>, attentionMask: LongArray): FloatArray {
        val dimensions = tokenEmbeddings[0].size
        val pooled = FloatArray(dimensions)
        var validTokens = 0f
        for (i in tokenEmbeddings.indices) {
            if (attentionMask[i] == 1L) {
                validTokens++
                for (d in 0 until dimensions) pooled[d] += tokenEmbeddings[i][d]
            }
        }
        for (d in 0 until dimensions) pooled[d] /= validTokens
        return l2Normalize(pooled)
    }

    private fun l2Normalize(vector: FloatArray): FloatArray {
        val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(vector.size) { vector[it] / norm }
    }

    companion object {
        fun fromAssets(
            context: Context,
            modelAsset: String = "model_quantized.onnx",
            tokenizerAsset: String = "tokenizer.json"
        ): MultilingualE5Embedder {
            val environment = OrtEnvironment.getEnvironment()
            // Модель — 118MB: чтение всего файла в ByteArray (как раньше для 23MB MiniLM) валит
            // приложение в OutOfMemoryError на дефолтном heap limit — грузим по пути к файлу,
            // ONNX Runtime читает его нативно, без копии в Java-куче.
            val modelFile = extractAssetToFile(context, modelAsset)
            val session = environment.createSession(modelFile.absolutePath)
            val tokenizerJson = context.assets.open(tokenizerAsset).use { it.reader().readText() }
            val tokenizer = UnigramTokenizer.fromTokenizerJson(tokenizerJson)
            return MultilingualE5Embedder(session, tokenizer, environment)
        }

        private fun extractAssetToFile(context: Context, assetName: String): java.io.File {
            val outFile = java.io.File(context.filesDir, assetName)
            if (!outFile.exists()) {
                context.assets.open(assetName).use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            return outFile
        }
    }
}
