package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.permissions.model.PermissionKind
import link.agroculturescare.permissions.model.PermissionProvider
import link.agroculturescare.permissions.model.PermissionResult
import kotlin.coroutines.CoroutineContext

class RequestCameraPermissionUseCase(private val provider: PermissionProvider, context: CoroutineContext, resolver: ExceptionsResolver) :
    BaseUseCase<Unit, PermissionResult>(context, resolver) {
    override suspend fun executeActual(param: Unit): PermissionResult {
        val current = provider.check(PermissionKind.CAMERA)
        return if (current.isGranted) current else provider.request(PermissionKind.CAMERA)
    }
}
