package link.agroculturescare.rag.domain.repository

import java.io.File
import link.agroculturescare.document.PdfReader
import link.agroculturescare.document.splitIntoChunks
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.retrieval.LexicalDocument
import link.agroculturescare.rag.retrieval.LexicalRetriever
import link.agroculturescare.rag.retrieval.buildContext
import link.agroculturescare.rag.retrieval.capPerSection
import link.agroculturescare.rag.retrieval.fuseByRank
import link.agroculturescare.rag.retrieval.isQueryInDomain
import link.agroculturescare.rag.retrieval.keepTopEntries
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.vectorstore.model.ScoredEmbedding
import link.agroculturescare.vectorstore.model.StoredEmbedding

/*
 * Числа портированы из MiniRag (minirag.config.AppConfig: TOP_RETRIEVAL, MAX_CHUNKS_PER_SECTION).
 * Candidate pool заведомо шире итогового контекста — иначе capPerSection нечего отбирать, он
 * просто урежет и без того короткий top-N.
 */
private const val CANDIDATE_POOL_SIZE = 8
private const val MAX_CHUNKS_PER_SECTION = 2

class RagRepository(
    private val embedder: MultilingualE5Embedder,
    private val vectorStore: VectorStore,
    private val llm: GemmaEngine,
    private val pdfReader: PdfReader
) {

    /*
     * Лексический индекс строится по всему корпусу и живёт до следующей индексации. Строить его
     * на каждый поиск накладно (токенизация всех чанков), а держать вечно нельзя — после
     * добавления документов он устареет и перестанет находить новое.
     */
    private var cachedLexicalRetriever: LexicalRetriever? = null
    private var cachedCorpus: Map<Long, StoredEmbedding>? = null

    private fun lexicalRetriever(): LexicalRetriever = cachedLexicalRetriever ?: LexicalRetriever(
        corpusById().map { (id, record) -> LexicalDocument(id = id, text = record.text) }
    ).also { cachedLexicalRetriever = it }

    private fun corpusById(): Map<Long, StoredEmbedding> =
        cachedCorpus ?: vectorStore.all().associateBy { it.id }.also { cachedCorpus = it }

    private fun invalidateCorpus() {
        cachedLexicalRetriever = null
        cachedCorpus = null
    }

    fun index(text: String) {
        vectorStore.put(label = text, vector = embedder.embedPassage(text))
        invalidateCorpus()
    }

    /**
     * Разбирает PDF на страницы -> чанки по структуре документа и индексирует каждый чанк
     * ВМЕСТЕ с его метаданными (страница/раздел/заголовок записи): без них retrieval не может
     * ни отделить записи друг от друга в контексте, ни ограничить выдачу по разделам.
     */
    fun indexDocument(filePath: String) {
        val pages = pdfReader.readPages(File(filePath))
        splitIntoChunks(pages).forEach { chunk ->
            val text = chunk.retrievalText()
            vectorStore.put(
                label = text,
                vector = embedder.embedPassage(text),
                page = chunk.page,
                section = chunk.section,
                title = chunk.title
            )
        }
        invalidateCorpus()
    }

    /**
     * Гибридный поиск: векторный плюс лексический (BM25), слитые по местам в ранжировании.
     *
     * Порядок шагов и почему он такой:
     * 1. dense — семантическая близость, ловит переформулировки;
     * 2. BM25 — точное совпадение термина, которое эмбеддинг «смазывает» (замерено: запись
     *    «Выпревание (полегание, "черная ножка")» не поднимается dense'ом даже в топ-15);
     * 3. слияние по местам ([fuseByRank]) — оценки двух методов несопоставимы по шкале;
     * 4. проверка «вопрос вообще по теме» — по лучшей ДИСТАНЦИИ, до слияния;
     * 5. отбор записей и лимит на раздел — против смешивания болезней в контексте.
     */
    fun search(query: String, maxResults: Int): List<RetrievedDocument> {
        val poolSize = maxOf(CANDIDATE_POOL_SIZE, maxResults)
        val queryVector = embedder.embedQuery(query)

        val dense = vectorStore.findNearest(queryVector, poolSize).map { it.toDocument() }
        if (!isQueryInDomain(dense)) return emptyList()

        val corpus = corpusById()
        val lexical = lexicalRetriever().search(query, poolSize)
            .mapNotNull { hit -> corpus[hit.id]?.toDocument(queryVector) }

        val byId = (dense + lexical).associateBy { it.id }
        val fusedOrder = fuseByRank(listOf(dense.map { it.id }, lexical.map { it.id }))
        val fused = fusedOrder.mapNotNull { byId[it] }

        return capPerSection(keepTopEntries(fused), maxPerSection = MAX_CHUNKS_PER_SECTION, maxTotal = maxResults)
    }

    /**
     * Каждый вызов — независимый вопрос-ответ: сбрасываем сессию LLM, чтобы контекст,
     * найденный для предыдущего запроса, не примешивался к текущему.
     */
    fun answer(query: String, maxResults: Int): String {
        val context = buildContext(search(query, maxResults))
        llm.resetSession()
        return llm.ask(buildPrompt(context, query))
    }

    /*
     * Правило про title портировано из системного промпта MiniRag (buildSystemPrompt в
     * minirag.agents.AgentFactory): без него модель склеивает факты соседних по контексту
     * записей справочника — все они описаны одинаковыми разделами, и разделить их можно
     * только по заголовку записи.
     */
    private fun buildPrompt(context: String, query: String) = """
        Ответь на вопрос, используя только информацию из контекста ниже.
        Если в контексте нет ответа, так и скажи — не придумывай.

        Контекст состоит из фрагментов разных записей справочника, разделённых строкой "---".
        В шапке каждого фрагмента указан [title=...] — название записи (болезни), к которой он
        относится. Отвечая про конкретную болезнь, используй факты ТОЛЬКО из тех фрагментов, где
        title совпадает с болезнью из вопроса. Не переноси факт из фрагмента про одну болезнь на
        другую, даже если оба фрагмента оказались в контексте.

        Контекст:
        $context

        Вопрос: $query
    """.trimIndent()
}

private fun ScoredEmbedding.toDocument() = RetrievedDocument(
    id = id,
    text = text,
    distance = distance,
    page = page,
    section = section,
    title = title
)

/**
 * Для фрагмента, который нашёл только лексический поиск, дистанции ещё нет — векторный поиск его
 * не возвращал. Считаем её здесь: векторы L2-нормализованы (см. MultilingualE5Embedder), поэтому
 * косинусная дистанция это 1 - скалярное произведение — та же метрика, что у ObjectBox (COSINE).
 */
private fun StoredEmbedding.toDocument(queryVector: FloatArray) = RetrievedDocument(
    id = id,
    text = text,
    distance = 1.0 - dotProduct(queryVector, vector),
    page = page,
    section = section,
    title = title
)

private fun dotProduct(a: FloatArray, b: FloatArray): Double {
    var sum = 0.0
    for (index in a.indices) sum += (a[index] * b[index]).toDouble()
    return sum
}
