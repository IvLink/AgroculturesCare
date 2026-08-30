package link.agroculturescare.embeddings

import java.text.Normalizer
import org.json.JSONObject

private const val MAX_INPUT_CHARS_PER_WORD = 100

/**
 * Ручная реализация BERT WordPiece-токенизации (Basic + WordPiece шаги, как в
 * оригинальном google-research/bert tokenization.py) — без нативных зависимостей,
 * т.к. HuggingFace tokenizers (Rust/JNI) не собирает нативную библиотеку под Android
 * (см. память feedback_prod_vs_test_source_sets и обсуждение выбора варианта 3).
 */
class BertWordPieceTokenizer(
    private val vocab: Map<String, Int>,
    private val maxSequenceLength: Int = 128
) {
    private val clsId = vocab.idOf("[CLS]")
    private val sepId = vocab.idOf("[SEP]")
    private val padId = vocab.idOf("[PAD]")
    private val unkId = vocab.idOf("[UNK]")

    class Encoding(val inputIds: LongArray, val attentionMask: LongArray, val tokenTypeIds: LongArray)

    fun encode(text: String): Encoding {
        val pieceIds = basicTokenize(text)
            .flatMap { wordpieceTokenize(it) }
            .take(maxSequenceLength - 2)
            .map { vocab[it] ?: unkId }

        val ids = LongArray(maxSequenceLength) { padId.toLong() }
        val mask = LongArray(maxSequenceLength)

        ids[0] = clsId.toLong()
        mask[0] = 1
        var i = 1
        for (id in pieceIds) {
            ids[i] = id.toLong()
            mask[i] = 1
            i++
        }
        ids[i] = sepId.toLong()
        mask[i] = 1

        return Encoding(ids, mask, LongArray(maxSequenceLength))
    }

    private fun basicTokenize(text: String): List<String> =
        text.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .flatMap { splitOnPunctuation(stripAccents(it.lowercase())) }

    private fun stripAccents(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }

    private fun splitOnPunctuation(word: String): List<String> {
        val tokens = mutableListOf<StringBuilder>()
        var startNewToken = true
        for (char in word) {
            if (isPunctuation(char)) {
                tokens += StringBuilder().append(char)
                startNewToken = true
            } else {
                if (startNewToken) tokens += StringBuilder()
                tokens.last().append(char)
                startNewToken = false
            }
        }
        return tokens.map { it.toString() }
    }

    private fun isPunctuation(char: Char): Boolean {
        val code = char.code
        if (code in 33..47 || code in 58..64 || code in 91..96 || code in 123..126) return true
        return when (Character.getType(char)) {
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt() -> true
            else -> false
        }
    }

    private fun wordpieceTokenize(token: String): List<String> {
        if (token.length > MAX_INPUT_CHARS_PER_WORD) return listOf("[UNK]")

        val subTokens = mutableListOf<String>()
        var start = 0
        while (start < token.length) {
            var end = token.length
            var matched: String? = null
            while (start < end) {
                val candidate = if (start > 0) "##${token.substring(start, end)}" else token.substring(start, end)
                if (vocab.containsKey(candidate)) {
                    matched = candidate
                    break
                }
                end--
            }
            if (matched == null) return listOf("[UNK]")
            subTokens += matched
            start = end
        }
        return subTokens
    }

    private fun Map<String, Int>.idOf(token: String): Int =
        this[token] ?: error("Токен $token отсутствует в vocab — некорректный tokenizer.json")

    companion object {
        fun fromTokenizerJson(json: String, maxSequenceLength: Int = 128): BertWordPieceTokenizer {
            val vocabJson = JSONObject(json).getJSONObject("model").getJSONObject("vocab")
            val vocab = HashMap<String, Int>(vocabJson.length())
            vocabJson.keys().forEach { token -> vocab[token] = vocabJson.getInt(token) }
            return BertWordPieceTokenizer(vocab, maxSequenceLength)
        }
    }
}
