package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.*
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.CoroutineContext

class SyncPushUseCase(private val local: PushLocalRepository, private val remote: PushRepository,
    private val registration: PushRegistrationIdProvider, private val operations: PushOperationsProvider,
    private val status: UseCase<Unit, PushStatus>, context: CoroutineContext, resolver: ExceptionsResolver) : BaseUseCase<Unit, PushStatus>(context, resolver) {
    override suspend fun executeActual(param: Unit): PushStatus = operations.exclusive {
        val binding = local.load()
        if (binding != null && (binding.enabled || binding.syncPending)) {
            try {
                if (binding.enabled) remote.register(binding.credential, registration.registrationId()) else remote.disable(binding.credential)
            } catch (failure: link.agroculturescare.core.error.BusinessException) {
                if (failure.key == PushErrorKeys.INVALID_BINDING) {
                    local.compareAndSet(binding, null)
                    registration.setAutoInit(false)
                }
                throw failure
            }
            local.compareAndSet(binding, binding.copy(syncPending = false))
        }
        status.execute(Unit).getOrThrow()
    }
}
