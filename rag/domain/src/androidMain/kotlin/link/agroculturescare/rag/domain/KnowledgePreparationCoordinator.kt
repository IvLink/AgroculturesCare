package link.agroculturescare.rag.domain

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class KnowledgePreparationCoordinator {
    private val mutex = Mutex()

    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock { block() }
}
