package link.agroculturescare.domain.exception

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import java.io.IOException
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.error.rethrowIfUnrecoverable

class WebSearchExceptionsResolver : ExceptionsResolver {
    override fun resolveException(exception: Throwable): BusinessException {
        val causes = exception.webSearchCauseChain()
        causes.forEach { it.rethrowIfUnrecoverable() }
        if (exception is BusinessException) return exception
        causes.filterIsInstance<ResponseException>().firstOrNull()?.let {
            return it.response.status.value.toWebSearchException(exception)
        }
        return when {
            causes.any { it is HttpRequestTimeoutException || it is ConnectTimeoutException ||
                it is SocketTimeoutException || it is java.net.SocketTimeoutException } -> WebSearchException(ErrorKeys.TIMEOUT, exception)
            causes.any { it is IOException } -> WebSearchException(ErrorKeys.CONNECTION, exception)
            else -> DefaultExceptionsResolver().resolveException(exception)
        }
    }
}
