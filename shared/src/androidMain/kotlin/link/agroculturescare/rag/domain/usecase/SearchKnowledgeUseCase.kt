package link.agroculturescare.rag.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.rag.domain.repository.KnowledgeSearchRepository
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.model.SearchKnowledgeParams

class SearchKnowledgeUseCase(
    private val repository: KnowledgeSearchRepository,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<SearchKnowledgeParams, List<RetrievedDocument>>(context, resolver) {

    override suspend fun executeActual(param: SearchKnowledgeParams) = repository.search(param.query, param.maxResults)
}
