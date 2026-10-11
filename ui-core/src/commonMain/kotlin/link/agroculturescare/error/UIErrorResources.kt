package link.agroculturescare.error

import androidx.compose.runtime.staticCompositionLocalOf
import link.agroculturescare.uicore.resources.*
import link.agroculturescare.core.error.ErrorKeys

internal class UIErrorResources {
    fun title(key: String?) = when (key) {
        ErrorKeys.CONNECTION -> Res.string.error_connection_title
        ErrorKeys.TIMEOUT -> Res.string.error_timeout_title
        ErrorKeys.SERVICE -> Res.string.error_service_title
        ErrorKeys.RATE_LIMIT -> Res.string.error_rate_limit_title
        ErrorKeys.AUTHORIZATION, ErrorKeys.NOT_CONFIGURED -> Res.string.error_search_unavailable_title
        ErrorKeys.REQUEST_REJECTED -> Res.string.error_request_rejected_title
        ErrorKeys.INVALID_RESPONSE -> Res.string.error_invalid_response_title
        else -> Res.string.error_title
    }
    fun description(key: String?) = when (key) {
        ErrorKeys.CONNECTION -> Res.string.error_connection_description
        ErrorKeys.TIMEOUT -> Res.string.error_timeout_description
        ErrorKeys.SERVICE -> Res.string.error_service_description
        ErrorKeys.RATE_LIMIT -> Res.string.error_rate_limit_description
        ErrorKeys.AUTHORIZATION, ErrorKeys.NOT_CONFIGURED -> Res.string.error_search_unavailable_description
        ErrorKeys.REQUEST_REJECTED -> Res.string.error_request_rejected_description
        ErrorKeys.INVALID_RESPONSE -> Res.string.error_invalid_response_description
        else -> null
    }
    val unknown = Res.string.error_unknown
    val retry = Res.string.error_retry
    val dismiss = Res.string.error_dismiss
}

internal val LocalUIErrorResources = staticCompositionLocalOf { UIErrorResources() }
