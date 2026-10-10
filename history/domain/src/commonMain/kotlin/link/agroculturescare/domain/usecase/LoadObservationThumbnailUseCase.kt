package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.HistoryRepository
import kotlin.coroutines.CoroutineContext

class LoadObservationThumbnailUseCase(private val repository: HistoryRepository, context: CoroutineContext, resolver: ExceptionsResolver) :
    BaseUseCase<String, ByteArray?>(context, resolver) {
    override suspend fun executeActual(param: String): ByteArray? {
        require(param.isNotBlank())
        return repository.thumbnail(param)
    }
}
