package link.agroculturescare.retrieval

/** Документ корпуса для лексического индекса: идентичность плюс текст, больше ничего не нужно. */
data class LexicalDocument(val id: Long, val text: String)
