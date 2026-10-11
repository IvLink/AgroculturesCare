package link.agroculturescare.domain.exception

import link.agroculturescare.core.error.ErrorKeys
import java.util.Collections
import java.util.IdentityHashMap

internal fun Int.toWebSearchException(cause: Throwable? = null): WebSearchException = WebSearchException(
    key = when (this) {
        401, 403 -> ErrorKeys.AUTHORIZATION
        429 -> ErrorKeys.RATE_LIMIT
        in 500..599 -> ErrorKeys.SERVICE
        else -> ErrorKeys.REQUEST_REJECTED
    },
    cause = cause,
    statusCode = this,
)

/** Ktor may wrap body-read failures in ClosedByteChannelException more than once. */
internal fun Throwable.webSearchCauseChain(): List<Throwable> {
    val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    return generateSequence(this) { it.cause }.takeWhile { seen.add(it) }.toList()
}
