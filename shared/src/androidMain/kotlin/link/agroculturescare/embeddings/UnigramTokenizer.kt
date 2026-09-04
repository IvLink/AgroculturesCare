package link.agroculturescare.embeddings

import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_SEQUENCE_LENGTH = 128
private const val METASPACE = '▁' // '▁' — заменяет пробел, отмечает начало слова
private const val UNK_PENALTY = -20.0

/*
 * Символы, которые эталонная нормализация превращает в обычный пробел. Важнее всего здесь перевод
 * строки (\u000A): текст фрагментов приходит из PDF с переводами строк, и без этой замены каждый
 * из них становился <unk>, а следующее за ним слово теряло метку начала слова ('▁') — то есть
 * эмбеддер и cross-encoder видели не тот текст, что HF-эталон, молча и без единой ошибки.
 */
private val SPACE_LIKE_CHARS: Set<Char> = buildSet {
    addAll(listOf('\u0009', '\u000A', '\u000C', '\u000D', '\u0020', '\u00A0', '\u1680'))
    addAll(('\u2000'..'\u200A').toList())
    addAll(listOf('\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\u200B', '\uFEFF'))
}

/**
 * Управляющие символы, которые эталон выбрасывает целиком, а не заменяет пробелом. Разделение
 * между этим набором и [SPACE_LIKE_CHARS] снято замером, а не взято из описания формата: например
 * \u000B (vertical tab) эталон удаляет, хотя по смыслу это пробельный символ.
 */
private val DISCARDED_CHARS: Set<Char> = buildSet {
    addAll(('\u0001'..'\u0008').toList())
    add('\u000B')
    addAll(('\u000E'..'\u001F').toList())
    add('\u007F')
}

/**
 * SentencePiece Unigram-токенизация (XLM-RoBERTa/multilingual-e5-совместимая):
 * нормализация -> Metaspace pre-tokenizer (разбивка по словам) -> Viterbi-сегментация
 * каждого слова по юниграм log-вероятностям словаря -> обёртка <s> ... </s>.
 *
 * Нормализация — приближение: оригинальный SentencePiece использует предкомпилированную
 * charsmap-таблицу (бинарный трай на ~300К+ правил из tokenizer.json), которую мы не портируем
 * побайтово. Вместо неё: приведение пробельных символов (см. SPACE_LIKE_CHARS) к обычному
 * пробелу, выбрасывание управляющих (DISCARDED_CHARS), NFKC и схлопывание повторных пробелов.
 *
 * Обе таблицы символов получены не из документации, а замером: каждый символ прогонялся через
 * эталонную библиотеку HF `tokenizers` на этом же tokenizer.json, и в набор попало то, что она
 * фактически превращает в пробел или удаляет. Поэтому, например,  (vertical tab) стоит в
 * удаляемых, а не в пробельных, хотя интуиция подсказывает обратное.
 *
 * Соответствие эталону проверяется RerankerTokenizerFidelityTest по точным id токенов.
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

    /** Кусочки без спецтокенов, обрезки и padding — общая основа для [encode] и [encodePair]. */
    private fun pieceIds(text: String): List<Int> =
        segmentIntoWords(normalize(text))
            .flatMap { viterbiSegment(it) }
            .map { tokenIds[it] ?: unkId }

    /**
     * Пара (запрос, документ) для cross-encoder'а в формате XLM-RoBERTa: `<s> A </s> </s> B </s>`.
     *
     * Шаблон не выведен по памяти, а взят из `post_processor.pair` в tokenizer.json самой модели
     * (bge-reranker-v2-m3): у всех частей `type_id = 0`, поэтому token_type_ids модели не нужны —
     * это сходится с `type_vocab_size: 1` в её config.json.
     *
     * Без обрезки и без padding: длина нужна вызывающему, чтобы решить, помещается ли окно в
     * лимит модели (см. BgeReranker — там окно ужимается, пока не влезет).
     */
    fun encodePair(first: String, second: String): List<Int> =
        listOf(bosId) + pieceIds(first) + listOf(eosId, eosId) + pieceIds(second) + listOf(eosId)

    /** Идентификатор padding-токена — нужен для выравнивания батча в cross-encoder'е. */
    fun padTokenId(): Int = padId

    fun encode(text: String): Encoding {
        val pieceIds = pieceIds(text).take(maxSequenceLength - 2)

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
        val mapped = buildString(text.length) {
            for (character in text) {
                when {
                    character in SPACE_LIKE_CHARS -> append(' ')
                    character in DISCARDED_CHARS -> Unit
                    else -> append(character)
                }
            }
        }
        val nfkc = Normalizer.normalize(mapped, Normalizer.Form.NFKC)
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
