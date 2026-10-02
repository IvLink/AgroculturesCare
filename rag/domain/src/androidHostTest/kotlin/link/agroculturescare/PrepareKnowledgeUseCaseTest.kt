package link.agroculturescare

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.document.BundledKnowledge
import link.agroculturescare.data.repository.RagRepositoryImpl
import link.agroculturescare.domain.KnowledgePreparationCoordinator
import link.agroculturescare.domain.usecase.PrepareKnowledgeUseCase

internal class PrepareKnowledgeUseCaseTest {
    @Test
    fun whenIndexIsFreshThenNothingIsRebuilt() = runBlocking {
        val repository = RecordingRepository(hasIndex = true)
        val source = RecordingSource(indexed = true)
        val useCase = useCase(repository, source)

        val result = useCase.execute(Unit).getOrThrow()

        assertFalse(result, "уже проиндексированный справочник не должен переиндексироваться")
        assertEquals(0, repository.clearCalls)
        assertTrue(repository.indexedMarkdown.isEmpty())
        assertEquals(0, source.forgetCalls)
    }

    @Test
    fun whenIndexIsStaleThenItIsRebuilt() = runBlocking {
        val repository = RecordingRepository(hasIndex = false)
        val source = RecordingSource(indexed = false)
        val useCase = useCase(repository, source)

        val result = useCase.execute(Unit).getOrThrow()

        assertTrue(result, "устаревший индекс должен быть перестроен")
        assertEquals(1, repository.clearCalls)
        assertEquals(listOf("# Tomato knowledge"), repository.indexedMarkdown)
        assertEquals(1, source.forgetCalls)
        assertEquals(1, source.markCalls)
    }

    private fun useCase(repository: RagRepositoryImpl, bundled: BundledKnowledge) = PrepareKnowledgeUseCase(
        repository = repository, bundled = bundled,
        coordinator = KnowledgePreparationCoordinator(),
        context = EmptyCoroutineContext, resolver = DefaultExceptionsResolver()
    )
}

/** Создаёт экземпляр без вызова конструктора — поля не используются в переопределённых методах. */
private inline fun <reified T> createUninitialized(): T {
    val unsafe = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").let {
        it.isAccessible = true; it.get(null) as sun.misc.Unsafe
    }
    return unsafe.allocateInstance(T::class.java) as T
}

private class RecordingRepository(private val hasIndex: Boolean) : RagRepositoryImpl(
    createUninitialized(), createUninitialized(), lazy { createUninitialized() }, null
) {
    var clearCalls = 0
    val indexedMarkdown = mutableListOf<String>()
    override fun hasIndex(): Boolean = hasIndex
    override fun clearIndex() { clearCalls++ }
    override fun index(text: String) = Unit
    override fun indexMarkdown(markdown: String) { indexedMarkdown += markdown }
}

private class RecordingSource(private val indexed: Boolean) : BundledKnowledge() {
    var forgetCalls = 0
    var markCalls = 0
    override fun isIndexed(): Boolean = indexed
    override fun readMarkdown(): String = "# Tomato knowledge"
    override fun markIndexed() { markCalls++ }
    override fun forgetIndexed() { forgetCalls++ }
}
