package link.agroculturescare.rerank

/** Кандидат на переоценку: идентичность плюс текст, который увидит cross-encoder. */
data class RerankCandidate(val id: Long, val text: String)
