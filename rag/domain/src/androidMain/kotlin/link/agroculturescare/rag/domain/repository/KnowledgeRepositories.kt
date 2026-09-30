package link.agroculturescare.rag.domain.repository

import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.rag.model.RetrievedDocument

interface KnowledgeIndexRepository {
    fun hasIndex(): Boolean

    fun clearIndex()

    fun index(text: String)

    fun indexMarkdown(markdown: String)
}

interface KnowledgeSearchRepository {
    fun search(query: String, maxResults: Int): List<RetrievedDocument>
}

interface KnowledgeAnswerRepository {
    fun answer(query: String, maxResults: Int): KnowledgeAnswer
}
