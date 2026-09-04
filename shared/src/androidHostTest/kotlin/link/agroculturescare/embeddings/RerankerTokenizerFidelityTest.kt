package link.agroculturescare.embeddings

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.json.JSONArray
import org.junit.Test

/**
 * Сверяет нашу реализацию токенизации пар с эталоном HuggingFace.
 *
 * Зачем: [UnigramTokenizer] — ручной порт, а не обёртка над библиотекой HF (её нет на Android).
 * Cross-encoder оценивает пару (запрос, документ) по конкретным id токенов: разойдись мы с
 * эталоном хоть на один — модель получит на вход не тот текст, а score останутся правдоподобными
 * на вид числами. Такую ошибку нельзя заметить по ответам, только прямой сверкой.
 *
 * Эталон в reranker_tokenizer_reference.json снят библиотекой `tokenizers` (тот же Rust-код,
 * что стоит за HuggingFaceTokenizer в MiniRag) с tokenizer.json самой bge-reranker-v2-m3.
 */
class RerankerTokenizerFidelityTest {

    private val tokenizer = UnigramTokenizer.fromTokenizerJson(
        File("src/androidMain/assets/tokenizer.json").readText()
    )

    private val reference = JSONArray(
        File("src/androidHostTest/resources/reranker_tokenizer_reference.json").readText()
    )

    @Test
    fun `encodePair matches huggingface reference ids`() {
        assertTrue(reference.length() >= 5, "эталон подозрительно мал: ${reference.length()}")

        for (index in 0 until reference.length()) {
            val sample = reference.getJSONObject(index)
            val query = sample.getString("query")
            val expectedIds = sample.getJSONArray("ids").let { array ->
                List(array.length()) { array.getInt(it) }
            }

            assertEquals(
                expectedIds,
                tokenizer.encodePair(query, sample.getString("document")),
                "расхождение с эталоном HuggingFace на паре: \"$query\""
            )
        }
    }

    /**
     * Шаблон пары XLM-RoBERTa: `<s> A </s> </s> B </s>`. Проверяется отдельно от id, потому что
     * при неверном шаблоне cross-encoder не «чуть ошибается», а вообще не видит границу между
     * запросом и документом.
     */
    @Test
    fun `pair template wraps both parts with expected special tokens`() {
        val ids = tokenizer.encodePair("привет", "hello world")

        assertEquals(0, ids.first(), "первым должен идти <s>")
        assertEquals(2, ids.last(), "последним должен идти </s>")
        assertEquals(listOf(2, 2), ids.subList(2, 4), "запрос и документ разделяет пара </s> </s>")
        assertEquals(1, tokenizer.padTokenId(), "<pad> в этом словаре имеет id 1")
    }
}
