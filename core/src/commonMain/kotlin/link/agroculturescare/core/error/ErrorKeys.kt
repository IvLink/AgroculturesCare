package link.agroculturescare.core.error

/** Stable, platform-independent identifiers for localized service feedback. */
object ErrorKeys {
    const val CONNECTION = "network.connection"
    const val TIMEOUT = "network.timeout"
    const val SERVICE = "service.unavailable"
    const val RATE_LIMIT = "service.rate_limit"
    const val AUTHORIZATION = "service.authorization"
    const val REQUEST_REJECTED = "service.request_rejected"
    const val INVALID_RESPONSE = "service.invalid_response"
    const val NOT_CONFIGURED = "service.not_configured"
}
