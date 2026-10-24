package link.agroculturescare.core.error

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Captures recoverable failures, never cancellation or fatal errors.
 *
 * Checks the caller's operation, not its owner scope. A dependency may return normally or
 * throw an ordinary exception after cancellation (for example after NonCancellable cleanup).
 * This boundary must reject both outcomes before they reach fallback/resolution/publication.
 * It does not interrupt blocking work or roll back side effects performed inside [block].
 */
suspend inline fun <T> runCatchingCancellable(crossinline block: suspend () -> T): Result<T> {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    return try {
        val value = block()
        caller.ensureActive()
        Result.success(value)
    } catch (failure: Throwable) {
        failure.rethrowIfUnrecoverable()
        caller.ensureActive()
        Result.failure(failure)
    }
}
