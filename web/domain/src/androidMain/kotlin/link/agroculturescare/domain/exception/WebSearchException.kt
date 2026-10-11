package link.agroculturescare.domain.exception

import link.agroculturescare.core.error.BusinessException

/** Preserve diagnostics in cause; never expose request headers, credentials or response bodies. */
class WebSearchException(key: String, cause: Throwable? = null, statusCode: Int? = null) :
    BusinessException.WarningException(cause = cause, id = statusCode?.toString(), key = key)
