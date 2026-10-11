package link.agroculturescare.data.repository

import io.ktor.client.HttpClient
import link.agroculturescare.data.remote.WebSearchNetworkSource
import link.agroculturescare.data.remote.WebSearchNetworkSourceImpl
import link.agroculturescare.web.model.SerperConfig
import link.agroculturescare.web.model.WebSearchResult

/*
 * /shopping, а не /search: для сценариев этого репозитория (цена/наличие/где купить) обычный
 * органический поиск даёт в основном блоги/соцсети (см. историю MiniRAG — 40/40 релевантных
 * результатов на /shopping против почти пустой/мусорной выдачи на /search).
 */
class WebSearchRepositoryImpl(private val source: WebSearchNetworkSource) {
    constructor(httpClient: HttpClient, config: SerperConfig) : this(WebSearchNetworkSourceImpl(httpClient, config))

    suspend fun search(query: String, recency: String?, maxResults: Int): List<WebSearchResult> =
        source.search(query, recency, maxResults)
}
