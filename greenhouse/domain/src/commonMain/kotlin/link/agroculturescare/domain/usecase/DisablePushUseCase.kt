package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.*
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

class DisablePushUseCase(private val local: PushLocalRepository, private val remote: PushRepository,
    private val registration: PushRegistrationIdProvider, private val scheduler: PushSyncScheduler,
    private val operations: PushOperationsProvider, private val status: UseCase<Unit, PushStatus>,
    context: CoroutineContext, resolver: ExceptionsResolver) : BaseUseCase<Unit, PushStatus>(context, resolver) {
    override suspend fun executeActual(param: Unit): PushStatus {
        val binding = local.load()
        withContext(NonCancellable) {
            registration.setAutoInit(false)
            if (binding != null) {
                local.save(binding.copy(enabled = false, syncPending = true))
                scheduler.schedule()
            }
        }
        coroutineContext.ensureActive()
        if (binding != null) {
            val disabled = binding.copy(enabled = false, syncPending = true)
            operations.exclusive {
                try { remote.disable(disabled.credential) }
                catch (failure: link.agroculturescare.core.error.BusinessException) {
                    if (failure.key != PushErrorKeys.INVALID_BINDING) throw failure
                    local.compareAndSet(disabled, null)
                }
                local.compareAndSet(disabled, disabled.copy(syncPending = false))
            }
        }
        return status.execute(Unit).getOrThrow()
    }
}
