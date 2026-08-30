package link.agroculturescare.rag.domain.repository

import link.agroculturescare.embeddings.MiniLmEmbedder
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.vectorstore.VectorStore

class RagRepository(
    private val embedder: MiniLmEmbedder,
    private val vectorStore: VectorStore
) {

    fun index(text: String) {
        vectorStore.put(label = text, vector = embedder.embed(text))
    }

    fun search(query: String, maxResults: Int): List<RetrievedDocument> =
        vectorStore.findNearest(embedder.embed(query), maxResults)
            .map { RetrievedDocument(text = it.text, distance = it.distance) }
}
