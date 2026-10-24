package link.agroculturescare.core.error

/**
 * Runs an operation and delivers its outcome only while the calling operation is active.
 * Keep publication in the non-suspending callbacks, not inside [operation].
 * Recoverable success-handler failures still reach [onFailure]; cancellation/fatal escape.
 * No new Job/scope is created, so lifecycle ownership and structured concurrency are retained.
 */
suspend fun <T> handleCancellable(
    operation: suspend () -> T,
    onSuccess: (T) -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    runCatchingCancellable {
        val value = runCatchingCancellable(operation).getOrThrow()
        onSuccess(value)
    }.onFailure(onFailure)
}
