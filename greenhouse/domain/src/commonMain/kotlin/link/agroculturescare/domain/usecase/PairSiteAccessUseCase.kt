package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.*
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.SiteAccessLocalRepository
import link.agroculturescare.data.repository.SiteAccessRepository
import link.agroculturescare.domain.SiteAccessEvents
import link.agroculturescare.greenhouse.model.SiteAccessErrorKeys
import kotlin.coroutines.CoroutineContext

class PairSiteAccessUseCase(private val local: SiteAccessLocalRepository, private val remote: SiteAccessRepository,
    private val events: SiteAccessEvents, context: CoroutineContext, resolver: ExceptionsResolver) : BaseUseCase<String, Unit>(context, resolver) {
    override suspend fun executeActual(param: String) {
        val code = param.trim().uppercase()
        if (!code.matches(Regex("[A-Z2-7]{8}"))) throw BusinessException.WarningException(null, key = SiteAccessErrorKeys.CODE)
        val binding = remote.pair(code, local.installationId())
        local.save(binding)
        events.onAuthorized()
    }
}
