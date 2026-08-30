package link.agroculturescare.embeddings

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlin.math.sqrt

/**
 * Sentence-embedding поверх all-MiniLM-L6-v2: токенизация -> инференс -> mean pooling
 * по attention_mask -> L2-нормализация. Модель отдаёт эмбеддинг на токен
 * (last_hidden_state), а не готовый sentence-эмбеддинг — pooling обязателен.
 */
class MiniLmEmbedder(
    private val session: OrtSession,
    private val tokenizer: BertWordPieceTokenizer,
    private val environment: OrtEnvironment = OrtEnvironment.getEnvironment()
) {
    init {
        val expectedInputs = setOf("input_ids", "attention_mask", "token_type_ids")
        check(session.inputNames.containsAll(expectedInputs)) {
            "Модель ожидает входы ${session.inputNames}, а не $expectedInputs — проверь экспорт ONNX"
        }
    }

    fun embed(text: String): FloatArray {
        val encoding = tokenizer.encode(text)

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
            modelAsset: String = "model_qint8_arm64.onnx",
            tokenizerAsset: String = "tokenizer.json"
        ): MiniLmEmbedder {
            val environment = OrtEnvironment.getEnvironment()
            val modelBytes = context.assets.open(modelAsset).use { it.readBytes() }
            val session = environment.createSession(modelBytes)
            val tokenizerJson = context.assets.open(tokenizerAsset).use { it.reader().readText() }
            val tokenizer = BertWordPieceTokenizer.fromTokenizerJson(tokenizerJson)
            return MiniLmEmbedder(session, tokenizer, environment)
        }
    }
}
