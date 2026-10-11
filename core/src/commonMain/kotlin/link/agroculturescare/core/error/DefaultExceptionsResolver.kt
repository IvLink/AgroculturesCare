package link.agroculturescare.core.error

class DefaultExceptionsResolver : ExceptionsResolver {
    override fun resolveException(exception: Throwable): BusinessException {
        exception.rethrowIfUnrecoverable()
        return when (exception) {
            is BusinessException -> exception
            else -> BusinessException.WarningException(cause = exception, message = exception.message)
        }
    }
}
