package link.agroculturescare.scan.domain.exception

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ExceptionsResolver

class ScanExceptionsResolver : ExceptionsResolver {
    override fun resolveException(exception: Throwable): BusinessException = when (exception) {
        is BusinessException -> exception
        else -> LeafDetectionFailedException(exception)
    }
}
