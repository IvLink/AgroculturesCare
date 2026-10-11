package link.agroculturescare.data.remote

import link.agroculturescare.web.model.WebSearchResult

interface WebSearchNetworkSource {
    suspend fun search(query: String, recency: String?, maxResults: Int): List<WebSearchResult>
}
