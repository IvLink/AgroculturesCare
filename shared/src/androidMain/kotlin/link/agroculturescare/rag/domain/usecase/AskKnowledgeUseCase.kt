package link.agroculturescare.rag.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.model.AskKnowledgeParams

class AskKnowledgeUseCase(
    private val repository: RagRepository,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<AskKnowledgeParams, String>(context, resolver) {

    override suspend fun executeActual(param: AskKnowledgeParams) =
        repository.answer(param.query, param.maxResults)
}
