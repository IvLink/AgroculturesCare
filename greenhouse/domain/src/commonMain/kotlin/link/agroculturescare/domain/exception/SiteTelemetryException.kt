package link.agroculturescare.domain.exception

import link.agroculturescare.core.error.BusinessException

class SiteTelemetryException(key: String, cause: Throwable? = null, statusCode: Int? = null) :
    BusinessException.BlockingException(cause, id = statusCode?.toString(), key = key)
