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

    /** Required content is unavailable; presentation offers retry of the failed loader. */
    open class BlockingException(
        cause: Throwable?,
        id: String? = null,
        key: String? = null,
        message: String? = null
    ) : BusinessException(cause, id, key, message)

    /** Optional operation failed; usable content stays visible with inline feedback. */
    open class WarningException(
        cause: Throwable?,
        id: String? = null,
        key: String? = null,
        message: String? = null
    ) : BusinessException(cause, id, key, message)
}
