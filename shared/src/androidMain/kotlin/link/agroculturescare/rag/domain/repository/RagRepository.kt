package link.agroculturescare.rag.domain.repository

import java.io.File
import link.agroculturescare.document.PdfReader
import link.agroculturescare.document.splitIntoChunks
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.vectorstore.VectorStore

class RagRepository(
    private val embedder: MultilingualE5Embedder,
    private val vectorStore: VectorStore,
    private val llm: GemmaEngine,
    private val pdfReader: PdfReader
) {

    fun index(text: String) {
        vectorStore.put(label = text, vector = embedder.embedPassage(text))
    }

    /** Разбирает PDF на страницы -> чанки по структуре документа и индексирует каждый чанк. */
    fun indexDocument(filePath: String) {
        val pages = pdfReader.readPages(File(filePath))
        splitIntoChunks(pages).forEach { chunk -> index(chunk.retrievalText()) }
    }

    fun search(query: String, maxResults: Int): List<RetrievedDocument> =
        vectorStore.findNearest(embedder.embedQuery(query), maxResults)
            .map { RetrievedDocument(text = it.text, distance = it.distance) }

    /**
     * Каждый вызов — независимый вопрос-ответ: сбрасываем сессию LLM, чтобы контекст,
     * найденный для предыдущего запроса, не примешивался к текущему.
     */
    fun answer(query: String, maxResults: Int): String {
        val context = search(query, maxResults).joinToString("\n\n") { it.text }
        llm.resetSession()
        return llm.ask(buildPrompt(context, query))
    }

    private fun buildPrompt(context: String, query: String) = """
        Ответь на вопрос, используя только информацию из контекста ниже.
        Если в контексте нет ответа, так и скажи — не придумывай.

        Контекст:
        $context

        Вопрос: $query
    """.trimIndent()
}
