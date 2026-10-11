package link.agroculturescare.domain.exception

import kotlinx.coroutines.CancellationException
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.error.ExceptionsResolver

class PermissionExceptionsResolver : ExceptionsResolver {
    private val delegate = DefaultExceptionsResolver()
    override fun resolveException(exception: Throwable): BusinessException {
        // Host/configuration cancellation is not a denial or a business failure.
        if (exception is CancellationException) throw exception
        return delegate.resolveException(exception)
    }
}
