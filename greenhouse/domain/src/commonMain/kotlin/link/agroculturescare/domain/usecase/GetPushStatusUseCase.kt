package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.PushLocalRepository
import link.agroculturescare.domain.PushAvailabilityProvider
import link.agroculturescare.greenhouse.model.PushStatus
import kotlin.coroutines.CoroutineContext
import link.agroculturescare.data.local.SiteAccessLocalSource

class GetPushStatusUseCase(private val local: PushLocalRepository, private val availability: PushAvailabilityProvider,
    context: CoroutineContext, resolver: ExceptionsResolver, private val access: SiteAccessLocalSource? = null) : BaseUseCase<Unit, PushStatus>(context, resolver) {
    override suspend fun executeActual(param: Unit): PushStatus {
        val binding = local.load()
        return PushStatus(availability.supported(), binding != null || access?.load() != null, binding?.enabled == true,
            availability.permissionGranted(), binding?.syncPending == true)
    }
}
