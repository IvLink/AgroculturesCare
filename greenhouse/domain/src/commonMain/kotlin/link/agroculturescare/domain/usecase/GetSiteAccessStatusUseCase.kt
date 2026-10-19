package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.SiteAccessLocalRepository
import kotlin.coroutines.CoroutineContext

class GetSiteAccessStatusUseCase(private val local: SiteAccessLocalRepository, context: CoroutineContext,
    resolver: ExceptionsResolver) : BaseUseCase<Unit, Boolean>(context, resolver) {
    override suspend fun executeActual(param: Unit) = local.load() != null
}
