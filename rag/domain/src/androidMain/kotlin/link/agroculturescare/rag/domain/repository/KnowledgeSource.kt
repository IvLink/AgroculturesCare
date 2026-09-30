package link.agroculturescare.rag.domain.repository

interface KnowledgeSource {
    fun isIndexed(): Boolean

    fun readMarkdown(): String

    fun markIndexed()

    fun forgetIndexed()
}
