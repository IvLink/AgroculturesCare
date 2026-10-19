package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.*
import link.agroculturescare.core.usecase.*
import link.agroculturescare.data.repository.*
import link.agroculturescare.domain.*
import link.agroculturescare.greenhouse.model.*
import kotlin.coroutines.CoroutineContext
import link.agroculturescare.data.local.SiteAccessLocalSource

class EnablePushUseCase(private val local: PushLocalRepository, private val remote: PushRepository,
    private val registration: PushRegistrationIdProvider, private val operations: PushOperationsProvider,
    private val availability: PushAvailabilityProvider, private val scheduler: PushSyncScheduler,
    private val status: UseCase<Unit, PushStatus>, context: CoroutineContext, resolver: ExceptionsResolver,
    private val access: SiteAccessLocalSource? = null) : BaseUseCase<String, PushStatus>(context, resolver) {
    override suspend fun executeActual(param: String): PushStatus = operations.exclusive {
        if (!availability.supported() || !availability.permissionGranted()) throw BusinessException.WarningException(null, key = PushErrorKeys.FIREBASE)
        val old = local.load()
        val linked = access?.load() != null
        if (access != null && !linked) throw BusinessException.WarningException(null, key = SiteAccessErrorKeys.REQUIRED)
        val code = if (linked) "" else param.trim().uppercase()
        if (!linked && (old == null || code.isNotEmpty()) && !code.matches(Regex("[A-Z2-7]{8}"))) throw BusinessException.WarningException(null, key = PushErrorKeys.PAIRING_CODE)
        val fid = registration.registrationId()
        val binding = if (code.isEmpty() && old != null) {
            try { remote.register(old.credential, fid) }
            catch (failure: BusinessException) {
                if (failure.key == PushErrorKeys.INVALID_BINDING) {
                    local.compareAndSet(old, null)
                    registration.setAutoInit(false)
                }
                throw failure
            }
            old.copy(enabled = true, syncPending = false)
        } else remote.pair(code, local.installationId(), fid)
        if (old == null || local.load() == old) {
            local.save(binding)
            registration.setAutoInit(true)
        }
        scheduler.schedule()
        status.execute(Unit).getOrThrow()
    }
}
