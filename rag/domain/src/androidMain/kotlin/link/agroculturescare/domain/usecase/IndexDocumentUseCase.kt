package link.agroculturescare.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.RagRepositoryImpl
import link.agroculturescare.rag.model.IndexDocumentParams

class IndexDocumentUseCase(
    private val repository: RagRepositoryImpl,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<IndexDocumentParams, Unit>(context, resolver) {

    override suspend fun executeActual(param: IndexDocumentParams) =
        repository.indexMarkdown(param.markdown)
}
