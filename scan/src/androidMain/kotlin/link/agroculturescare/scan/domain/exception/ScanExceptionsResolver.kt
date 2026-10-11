package link.agroculturescare.scan.domain.exception

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.error.rethrowIfUnrecoverable

class ScanExceptionsResolver : ExceptionsResolver {
    override fun resolveException(exception: Throwable): BusinessException {
        exception.rethrowIfUnrecoverable()
        return when (exception) {
            is BusinessException -> exception
            else -> LeafDetectionFailedException(exception)
        }
    }
}
