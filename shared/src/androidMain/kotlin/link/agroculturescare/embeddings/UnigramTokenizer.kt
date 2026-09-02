package link.agroculturescare.embeddings

import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_SEQUENCE_LENGTH = 128
private const val METASPACE = '▁' // '▁' — заменяет пробел, отмечает начало слова
private const val UNK_PENALTY = -20.0

/**
 * SentencePiece Unigram-токенизация (XLM-RoBERTa/multilingual-e5-совместимая):
 * нормализация -> Metaspace pre-tokenizer (разбивка по словам) -> Viterbi-сегментация
 * каждого слова по юниграм log-вероятностям словаря -> обёртка <s> ... </s>.
 *
 * Нормализация — упрощение: оригинальный SentencePiece использует предкомпилированную
 * charsmap-таблицу (бинарный трай на ~300К+ правил замены символов из tokenizer.json),
 * которую мы не портируем побайтово — вместо неё NFKC + схлопывание повторных пробелов
 * (это ровно второй шаг того же normalizer.Sequence в оригинале). Обе схемы сходятся
 * к NFKC для реальных RU/EN текстов, так что расхождение с HF tokenizers маловероятно,
 * но байт-в-байт идентичности не гарантируем — см. обсуждение выбора токенизатора
 * (Unigram vs WordPiece) для multilingual-e5-small.
 */
class UnigramTokenizer(
    private val scores: Map<String, Double>,
    private val tokenIds: Map<String, Int>,
    private val unkId: Int,
    private val bosId: Int,
    private val eosId: Int,
    private val padId: Int,
    private val maxSequenceLength: Int = MAX_SEQUENCE_LENGTH
) {
    private val maxTokenLength = scores.keys.maxOf { it.length }

    class Encoding(val inputIds: LongArray, val attentionMask: LongArray, val tokenTypeIds: LongArray)

    fun encode(text: String): Encoding {
        val pieceIds = segmentIntoWords(normalize(text))
            .flatMap { viterbiSegment(it) }
            .take(maxSequenceLength - 2)
            .map { tokenIds[it] ?: unkId }

        val ids = LongArray(maxSequenceLength) { padId.toLong() }
        val mask = LongArray(maxSequenceLength)

        ids[0] = bosId.toLong()
        mask[0] = 1
        var i = 1
        for (id in pieceIds) {
            ids[i] = id.toLong()
            mask[i] = 1
            i++
        }
        ids[i] = eosId.toLong()
        mask[i] = 1

        return Encoding(ids, mask, LongArray(maxSequenceLength))
    }

    private fun normalize(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        return nfkc.replace(Regex(" {2,}"), " ")
    }

    /** Metaspace: пробел -> '▁', с обязательным ведущим '▁' (add_prefix_space), затем разбивка по словам. */
    private fun segmentIntoWords(text: String): List<String> {
        val withPrefix = if (text.startsWith(" ")) text else " $text"
        val withMetaspace = withPrefix.replace(' ', METASPACE)
        return withMetaspace
            .split(Regex("(?=$METASPACE)"))
            .filter { it.isNotEmpty() }
    }

    /** Viterbi: максимизирует сумму log-вероятностей вокабуляра по всем сегментациям слова. */
    private fun viterbiSegment(word: String): List<String> {
        val n = word.length
        if (n == 0) return emptyList()

        val bestScore = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val bestStart = IntArray(n + 1)
        bestScore[0] = 0.0

        for (end in 1..n) {
            for (start in maxOf(0, end - maxTokenLength) until end) {
                if (bestScore[start] == Double.NEGATIVE_INFINITY) continue
                val piece = word.substring(start, end)
                val pieceScore = scores[piece] ?: continue
                val candidate = bestScore[start] + pieceScore
                if (candidate > bestScore[end]) {
                    bestScore[end] = candidate
                    bestStart[end] = start
                }
            }
            // Символ без единого совпадения в словаре -> одиночный <unk>-кусок (byte_fallback
            // выключен в этом tokenizer.json), с большим, но конечным штрафом — иначе Viterbi
            // застревает на этой позиции.
            if (bestScore[end] == Double.NEGATIVE_INFINITY) {
                val prev = end - 1
                if (bestScore[prev] != Double.NEGATIVE_INFINITY) {
                    bestScore[end] = bestScore[prev] + UNK_PENALTY
                    bestStart[end] = prev
                }
            }
        }

        val pieces = mutableListOf<String>()
        var pos = n
        while (pos > 0) {
            val start = bestStart[pos]
            pieces += word.substring(start, pos)
            pos = start
        }
        pieces.reverse()

        return fuseUnknown(pieces)
    }

    /** fuse_unk: несколько идущих подряд неизвестных кусков схлопываются в один. */
    private fun fuseUnknown(pieces: List<String>): List<String> {
        val result = mutableListOf<String>()
        for (piece in pieces) {
            val isUnk = piece !in scores
            if (isUnk && result.lastOrNull()?.let { it !in scores } == true) continue
            result += piece
        }
        return result
    }

    companion object {
        fun fromTokenizerJson(json: String, maxSequenceLength: Int = MAX_SEQUENCE_LENGTH): UnigramTokenizer {
            val root = JSONObject(json)
            val model = root.getJSONObject("model")
            check(model.getString("type") == "Unigram") {
                "Ожидали Unigram-модель токенизатора, получили: ${model.getString("type")}"
            }

            val vocab: JSONArray = model.getJSONArray("vocab")
            val scores = HashMap<String, Double>(vocab.length())
            val tokenIds = HashMap<String, Int>(vocab.length())
            for (i in 0 until vocab.length()) {
                val entry = vocab.getJSONArray(i)
                val token = entry.getString(0)
                scores[token] = entry.getDouble(1)
                tokenIds[token] = i
            }

            return UnigramTokenizer(
                scores = scores,
                tokenIds = tokenIds,
                unkId = model.getInt("unk_id"),
                bosId = tokenIds.idOf("<s>"),
                eosId = tokenIds.idOf("</s>"),
                padId = tokenIds.idOf("<pad>"),
                maxSequenceLength = maxSequenceLength
            )
        }

        private fun Map<String, Int>.idOf(token: String): Int =
            this[token] ?: error("Токен $token отсутствует в vocab — некорректный tokenizer.json")
    }
}
