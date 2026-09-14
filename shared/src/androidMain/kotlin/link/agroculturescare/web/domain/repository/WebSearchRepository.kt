package link.agroculturescare.web.domain.repository

import link.agroculturescare.web.model.WebSearchResult

interface WebSearchRepository {
    suspend fun search(query: String, recency: String?, maxResults: Int): List<WebSearchResult>
}
