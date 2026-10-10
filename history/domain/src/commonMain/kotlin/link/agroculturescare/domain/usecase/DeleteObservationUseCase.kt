package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.HistoryRepository
import kotlin.coroutines.CoroutineContext

class DeleteObservationUseCase(private val repository: HistoryRepository, context: CoroutineContext, resolver: ExceptionsResolver) :
    BaseUseCase<String, Unit>(context, resolver) {
    override suspend fun executeActual(param: String) {
        require(param.isNotBlank())
        repository.delete(param)
    }
}
