package link.agroculturescare.rag.domain.repository

import java.io.File
import link.agroculturescare.document.PdfReader
import link.agroculturescare.document.splitIntoChunks
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.retrieval.buildContext
import link.agroculturescare.rag.retrieval.capPerSection
import link.agroculturescare.rag.retrieval.gateRelevant
import link.agroculturescare.rag.retrieval.keepRelevantEntries
import link.agroculturescare.vectorstore.VectorStore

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

    fun index(text: String) {
        vectorStore.put(label = text, vector = embedder.embedPassage(text))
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
    }

    /**
     * Достаём заведомо больше кандидатов, чем нужно, и отбираем с лимитом НА РАЗДЕЛ — иначе
     * плоский top-N набирается несколькими почти одинаковыми фрагментами одной записи и
     * вытесняет другие релевантные записи (см. capPerSection).
     */
    fun search(query: String, maxResults: Int): List<RetrievedDocument> {
        val candidates = vectorStore
            .findNearest(embedder.embedQuery(query), maxOf(CANDIDATE_POOL_SIZE, maxResults))
            .map {
                RetrievedDocument(
                    text = it.text,
                    distance = it.distance,
                    page = it.page,
                    section = it.section,
                    title = it.title
                )
            }
        val relevant = gateRelevant(candidates)
        val sameEntry = keepRelevantEntries(relevant)
        return capPerSection(sameEntry, maxPerSection = MAX_CHUNKS_PER_SECTION, maxTotal = maxResults)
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
