package link.agroculturescare.domain

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PushOperationsProvider {
    private val mutex = Mutex()
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }
}
