package link.agroculturescare.rag

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.rag.domain.KnowledgePreparationCoordinator
import link.agroculturescare.rag.domain.repository.KnowledgeIndexRepository
import link.agroculturescare.rag.domain.repository.KnowledgeSource
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase

internal class PrepareKnowledgeUseCaseTest {
    @Test
    fun whenTwoCallersPrepareConcurrentlyThenKnowledgeIsIndexedOnce() = runBlocking {
        val repository = RecordingKnowledgeIndexRepository()
        val source = BlockingKnowledgeSource()
        val coordinator = KnowledgePreparationCoordinator()
        val firstUseCase = useCase(repository, source, coordinator)
        val secondUseCase = useCase(repository, source, coordinator)

        val first = async(Dispatchers.Default) { firstUseCase.execute(Unit).getOrThrow() }
        assertTrue(source.firstReadStarted.await(5, TimeUnit.SECONDS))
        val second = async(Dispatchers.Default) { secondUseCase.execute(Unit).getOrThrow() }

        assertFalse(source.secondReadStarted.await(200, TimeUnit.MILLISECONDS))
        source.allowRead.countDown()

        assertEquals(true, first.await())
        assertEquals(false, second.await())
        assertEquals(1, repository.clearCalls.get())
        assertEquals(listOf("# Tomato knowledge"), repository.indexedMarkdown)
        assertEquals(1, source.markCalls.get())
    }

    private fun useCase(
        repository: KnowledgeIndexRepository,
        source: KnowledgeSource,
        coordinator: KnowledgePreparationCoordinator
    ) = PrepareKnowledgeUseCase(
        repository = repository,
        bundled = source,
        coordinator = coordinator,
        context = EmptyCoroutineContext,
        resolver = DefaultExceptionsResolver()
    )
}

private class RecordingKnowledgeIndexRepository : KnowledgeIndexRepository {
    val clearCalls = AtomicInteger()
    val indexedMarkdown = mutableListOf<String>()

    @Volatile
    private var indexed = false

    override fun hasIndex(): Boolean = indexed

    override fun clearIndex() {
        clearCalls.incrementAndGet()
        indexed = false
    }

    override fun index(text: String) = Unit

    override fun indexMarkdown(markdown: String) {
        synchronized(indexedMarkdown) { indexedMarkdown += markdown }
        indexed = true
    }
}

private class BlockingKnowledgeSource : KnowledgeSource {
    val firstReadStarted = CountDownLatch(1)
    val secondReadStarted = CountDownLatch(1)
    val allowRead = CountDownLatch(1)
    val markCalls = AtomicInteger()
    private val readCalls = AtomicInteger()

    @Volatile
    private var marked = false

    override fun isIndexed(): Boolean = marked

    override fun readMarkdown(): String {
        if (readCalls.incrementAndGet() == 1) {
            firstReadStarted.countDown()
        } else {
            secondReadStarted.countDown()
        }
        check(allowRead.await(5, TimeUnit.SECONDS)) { "Тест не разрешил чтение справочника." }
        return "# Tomato knowledge"
    }

    override fun markIndexed() {
        markCalls.incrementAndGet()
        marked = true
    }

    override fun forgetIndexed() {
        marked = false
    }
}
