package link.agroculturescare.core.error

sealed class BusinessException(
    cause: Throwable?,
    val id: String? = null,
    val key: String? = null,
    message: String? = null
) : ApplicationException(
    cause = cause,
    message = message
) {

    open class BlockingException(
        cause: Throwable?,
        id: String? = null,
        key: String? = null,
        message: String? = null
    ) : BusinessException(cause, id, key, message)

    open class WarningException(
        cause: Throwable?,
        id: String? = null,
        key: String? = null,
        message: String? = null
    ) : BusinessException(cause, id, key, message)
}
