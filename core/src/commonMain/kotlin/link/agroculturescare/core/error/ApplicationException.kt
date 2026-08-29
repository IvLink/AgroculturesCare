package link.agroculturescare.core.error

open class ApplicationException(
    cause: Throwable? = null,
    message: String? = null
) : Exception(message, cause)
