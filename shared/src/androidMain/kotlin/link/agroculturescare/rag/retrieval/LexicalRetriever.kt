package link.agroculturescare.rag.retrieval

import kotlin.math.ln

/*
 * Лексический поиск (BM25). Портирован из MiniRag (minirag.retrieval.LexicalRetriever) —
 * формула, коэффициенты, список стоп-слов и стеммер перенесены как есть.
 *
 * Зачем он нужен здесь, замерено (RecallProbeTest): в справочнике есть отдельная запись
 * «Выпревание (полегание, "черная ножка")», но dense-поиск не поднимает её ни на вопрос
 * «Почему у томата черная ножка...», ни на короткий запрос «черная ножка томата» — в топ-15 нет
 * ни одного фрагмента с этим термином. Эмбеддинг «смазывает» точный термин, BM25 находит его по
 * прямому совпадению.
 */
private val tokenRegex = Regex("""[\p{L}\p{Nd}]+""")

private val stopwords = setOf(
    "и", "в", "во", "не", "что", "он", "на", "я", "с", "со", "как", "а", "то", "все",
    "она", "так", "его", "но", "да", "ты", "к", "у", "же", "вы", "за", "бы", "по",
    "только", "ее", "мне", "было", "вот", "от", "меня", "еще", "нет", "о", "из",
    "ему", "теперь", "когда", "даже", "ну", "вдруг", "ли", "если", "уже", "или",
    "ни", "быть", "был", "него", "до", "вас", "нибудь", "опять", "уж", "вам",
    "ведь", "там", "потом", "себя", "ничего", "ей", "может", "они",
    "тут", "где", "есть", "надо", "ней", "для", "мы", "тебя", "их", "чем", "была",
    "сам", "чтоб", "без", "будто", "чего", "раз", "тоже", "себе", "под", "будет",
    "тогда", "кто", "этот", "того", "потому", "этого", "какой", "совсем",
    "ним", "здесь", "этом", "один", "почти", "мой", "тем", "чтобы", "нее", "какая",
    "об", "этой", "перед", "иногда", "лучше", "чуть", "том", "нельзя",
    "такой", "им", "более", "всегда", "конечно", "всю", "между", "какие",
    "также", "это", "эти", "при", "либо"
)

/*
 * Русский язык склоняет существительные, а название болезни в тексте встречается почти всегда
 * в словарной форме, тогда как вопрос пользователя — почти никогда («ножка» / «ножку» /
 * «ножки»). Без нормализации окончаний BM25 в принципе не может связать вопрос с текстом — это
 * не погрешность ранжирования, а полный лексический промах.
 *
 * Это не лемматизатор, а грубое отсечение частых окончаний: избыточный recall здесь не страшен,
 * точность дальше обеспечивают отбор записи и лимит на раздел.
 */
private val russianSuffixes = listOf(
    "иями", "иях", "ями", "ами", "его", "ому", "ыми", "ими",
    "ого", "ей", "ем", "ам", "ов", "ев", "ах", "ия", "ие",
    "ию", "ий", "ый", "ая", "ое", "ом", "им", "ым", "их",
    // Дописано к списку MiniRAG: без "ой"/"ую"/"ою"/"ые" одно и то же слово даёт РАЗНЫЕ основы,
    // и лексический поиск промахивается. Замерено: «черная ножка» -> "черн" (отсекается "ая"), а
    // «черной ножки» -> "черно" (отсекается только "й"), из-за чего вопрос «Какие симптомы у
    // черной ножки томата?» не находил запись «Выпревание (полегание, "черная ножка")» — её
    // score падал с 10.17 до 5.9 и наверх выходила чужая болезнь.
    "ой", "ую", "ою", "ые",
    "ых", "у", "ю", "а", "я", "ы", "и", "е", "о", "й", "ь"
).sortedByDescending { it.length }

private fun stem(word: String): String {
    for (suffix in russianSuffixes) {
        if (word.length - suffix.length >= 3 && word.endsWith(suffix)) {
            return word.substring(0, word.length - suffix.length)
        }
    }
    return word
}

internal fun tokenize(text: String): List<String> =
    tokenRegex.findAll(text.lowercase())
        .map { it.value }
        .filter { it.length > 2 && it !in stopwords }
        .map { stem(it) }
        .toList()

/** Документ корпуса для лексического индекса: идентичность плюс текст, больше ничего не нужно. */
data class LexicalDocument(val id: Long, val text: String)

data class LexicalHit(val id: Long, val score: Double)

class LexicalRetriever(documents: List<LexicalDocument>) {

    private val k1 = 1.5
    private val b = 0.75

    private val documentTokens: Map<Long, List<String>> =
        documents.associate { it.id to tokenize(it.text) }

    private val averageDocumentLength: Double =
        documentTokens.values
            .map { it.size }
            .average()
            .let { if (it.isNaN()) 0.0 else it }

    private val documentFrequency: Map<String, Int> =
        documentTokens.values
            .flatMap { it.toSet() }
            .groupingBy { it }
            .eachCount()

    private val totalDocuments = documents.size

    private fun idf(term: String): Double {
        val frequency = documentFrequency[term] ?: 0
        return ln(1.0 + (totalDocuments - frequency + 0.5) / (frequency + 0.5))
    }

    fun search(query: String, topN: Int): List<LexicalHit> {
        val queryTerms = tokenize(query).toSet()
        if (queryTerms.isEmpty() || totalDocuments == 0) return emptyList()

        return documentTokens
            .mapNotNull { (id, tokens) ->
                if (tokens.isEmpty()) return@mapNotNull null

                val termCounts = tokens.groupingBy { it }.eachCount()
                val documentLength = tokens.size.toDouble()
                var score = 0.0

                for (term in queryTerms) {
                    val termFrequency = termCounts[term] ?: continue
                    val numerator = termFrequency * (k1 + 1)
                    val denominator = termFrequency + k1 * (1 - b + b * documentLength / averageDocumentLength)
                    score += idf(term) * numerator / denominator
                }

                if (score <= 0.0) null else LexicalHit(id = id, score = score)
            }
            .sortedByDescending { it.score }
            .take(topN)
    }
}
