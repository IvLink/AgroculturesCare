package link.agroculturescare.runtime

import android.content.Context
import link.agroculturescare.core.android.resources.ResourceOwner
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.Module
import org.koin.dsl.module

/** Root app-graph lifetime. Explicit teardown is for graph shutdown/replacement and tests. */
class AgroApplicationRuntime(context: Context, components: List<Module>) : AutoCloseable {
    private val resources = ResourceOwner()
    private var closed = false
    private var container: Koin? = null

    init {
        try {
            startKoin {
                container = koin
                androidContext(context.applicationContext)
                modules(components + module { single { resources } })
            }
        } catch (failure: Throwable) {
            try { release() } catch (cleanupFailure: Throwable) {
                if (cleanupFailure !== failure) failure.addSuppressed(cleanupFailure)
            }
            throw failure
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        // Call after UI/background consumers have finished; screen exits do not close shared resources.
        release()
    }

    private fun release() {
        var failure: Throwable? = null
        try {
            container?.let { owned ->
                if (GlobalContext.getOrNull() === owned) stopKoin() else owned.close()
            }
        } catch (graphFailure: Throwable) { failure = graphFailure }
        try { resources.close() } catch (resourceFailure: Throwable) {
            val previous = failure
            if (previous == null) failure = resourceFailure
            else if (previous !== resourceFailure) previous.addSuppressed(resourceFailure)
        }
        failure?.let { throw it }
    }
}
