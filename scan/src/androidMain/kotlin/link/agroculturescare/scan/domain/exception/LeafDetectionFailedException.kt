package link.agroculturescare.scan.domain.exception

import link.agroculturescare.core.error.BusinessException

class LeafDetectionFailedException(
    cause: Throwable
) : BusinessException.WarningException(cause = cause, message = cause.message)
