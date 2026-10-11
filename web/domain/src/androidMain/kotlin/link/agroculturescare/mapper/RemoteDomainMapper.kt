package link.agroculturescare.mapper

import link.agroculturescare.remote.SerperShoppingResponse
import link.agroculturescare.web.model.WebSearchResult

internal fun SerperShoppingResponse.toDomain(maxResults: Int): List<WebSearchResult> = shopping
    .filter { it.link != null }
    .take(maxResults)
    .map { result ->
        WebSearchResult(result.title, result.link!!,
            listOfNotNull(result.price?.let { "Цена: ${it.trim().trimEnd('.')}" },
                result.source?.let { "Магазин: $it" }).joinToString(". "))
    }
