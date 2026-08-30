package link.agroculturescare.core.error

class DefaultExceptionsResolver : ExceptionsResolver {
    override fun resolveException(exception: Throwable): BusinessException = when (exception) {
        is BusinessException -> exception
        else -> BusinessException.WarningException(cause = exception, message = exception.message)
    }
}
