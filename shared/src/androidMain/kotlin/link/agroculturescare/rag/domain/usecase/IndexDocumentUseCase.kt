package link.agroculturescare.rag.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.model.IndexDocumentParams

class IndexDocumentUseCase(
    private val repository: RagRepository,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<IndexDocumentParams, Unit>(context, resolver) {

    override suspend fun executeActual(param: IndexDocumentParams) =
        repository.indexDocument(param.filePath)
}
