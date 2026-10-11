package link.agroculturescare.domain.usecase

import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.permissions.model.PermissionKind
import link.agroculturescare.permissions.model.PermissionProvider
import link.agroculturescare.permissions.model.PermissionResult
import kotlin.coroutines.CoroutineContext

class CheckPermissionUseCase(private val provider: PermissionProvider, context: CoroutineContext, resolver: ExceptionsResolver) :
    BaseUseCase<PermissionKind, PermissionResult>(context, resolver) {
    override suspend fun executeActual(param: PermissionKind): PermissionResult = provider.check(param)
}
