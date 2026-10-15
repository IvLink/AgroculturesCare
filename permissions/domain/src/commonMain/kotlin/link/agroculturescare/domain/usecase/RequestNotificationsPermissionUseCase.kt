package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.permissions.model.*
import kotlin.coroutines.CoroutineContext

class RequestNotificationsPermissionUseCase(private val provider: PermissionProvider, context: CoroutineContext,
    resolver: ExceptionsResolver) : BaseUseCase<Unit, PermissionResult>(context, resolver) {
    override suspend fun executeActual(param: Unit): PermissionResult {
        val current = provider.check(PermissionKind.NOTIFICATIONS)
        return if (current.isGranted) current else provider.request(PermissionKind.NOTIFICATIONS)
    }
}
