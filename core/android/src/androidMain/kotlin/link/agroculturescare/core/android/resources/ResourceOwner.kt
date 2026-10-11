package link.agroculturescare.core.android.resources

/** Owns app-graph resources without embedding their release policy in DI definitions. */
class ResourceOwner : AutoCloseable {
    private val lock = Any()
    private val entries = mutableListOf<Entry>()
    private var closed = false

    fun <T : Any> own(resource: T, release: (T) -> Unit): T {
        val rejected = synchronized(lock) {
            if (closed) true else {
                if (entries.none { it.resource === resource }) entries += Entry(resource) { release(resource) }
                false
            }
        }
        if (rejected) {
            val failure = IllegalStateException("Resource owner is closed")
            try { release(resource) } catch (releaseFailure: Throwable) { failure.addSuppressed(releaseFailure) }
            throw failure
        }
        return resource
    }

    override fun close() {
        val releases = synchronized(lock) {
            if (closed) return
            closed = true
            entries.asReversed().map { it.release }.also { entries.clear() }
        }
        var failure: Throwable? = null
        releases.forEach { release ->
            try { release() } catch (releaseFailure: Throwable) {
                val previous = failure
                if (previous == null) failure = releaseFailure
                else if (previous !== releaseFailure) previous.addSuppressed(releaseFailure)
            }
        }
        failure?.let { throw it }
    }

    private class Entry(val resource: Any, val release: () -> Unit)
}
