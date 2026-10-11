package link.agroculturescare.core.error

/** For mandatory feature loading/preparation. Optional operations use the warning resolver. */
class BlockingExceptionsResolver : ExceptionsResolver {
    override fun resolveException(exception: Throwable): BusinessException {
        exception.rethrowIfUnrecoverable()
        return when (exception) {
            is BusinessException -> exception
            else -> BusinessException.BlockingException(cause = exception, message = exception.message)
        }
    }
}
