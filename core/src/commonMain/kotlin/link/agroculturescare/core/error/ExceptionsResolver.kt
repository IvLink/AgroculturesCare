package link.agroculturescare.core.error

interface ExceptionsResolver {
    fun resolveException(exception: Throwable): BusinessException
}
