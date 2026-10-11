package link.agroculturescare.core.error

import kotlin.coroutines.cancellation.CancellationException

/** Cancellation and runtime failures are not recoverable business outcomes. */
fun Throwable.rethrowIfUnrecoverable() {
    if (this is CancellationException || this is Error) throw this
}
