package link.agroculturescare.web.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.web.domain.repository.WebSearchRepository
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult

class SearchWebUseCase(
    private val repository: WebSearchRepository,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<SearchWebParams, List<WebSearchResult>>(context, resolver) {

    override suspend fun executeActual(param: SearchWebParams): List<WebSearchResult> =
        repository.search(query = param.query, recency = param.recency, maxResults = param.maxResults)
}
