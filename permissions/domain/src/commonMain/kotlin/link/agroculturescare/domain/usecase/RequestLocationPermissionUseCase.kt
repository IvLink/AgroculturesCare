package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.permissions.model.PermissionKind
import link.agroculturescare.permissions.model.PermissionProvider
import link.agroculturescare.permissions.model.PermissionResult
import kotlin.coroutines.CoroutineContext

class RequestLocationPermissionUseCase(private val provider: PermissionProvider, context: CoroutineContext, resolver: ExceptionsResolver) :
    BaseUseCase<Unit, PermissionResult>(context, resolver) {
    override suspend fun executeActual(param: Unit): PermissionResult {
        // Approximate location is sufficient; do not request precise access again.
        val current = provider.check(PermissionKind.LOCATION)
        return if (current.isGranted) current else provider.request(PermissionKind.LOCATION)
    }
}
