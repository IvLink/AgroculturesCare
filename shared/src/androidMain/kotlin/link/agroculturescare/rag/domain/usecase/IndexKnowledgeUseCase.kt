package link.agroculturescare.rag.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.rag.domain.repository.KnowledgeIndexRepository
import link.agroculturescare.rag.model.IndexKnowledgeParams

class IndexKnowledgeUseCase(
    private val repository: KnowledgeIndexRepository,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<IndexKnowledgeParams, Unit>(context, resolver) {

    override suspend fun executeActual(param: IndexKnowledgeParams) = repository.index(param.text)
}
