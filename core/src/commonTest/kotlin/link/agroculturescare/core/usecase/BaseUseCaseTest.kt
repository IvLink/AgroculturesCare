package link.agroculturescare.core.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ExceptionsResolver
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class BaseUseCaseTest {
    private val resolved = BusinessException.WarningException(null, message = "resolved failure")
    private val resolverInputs = mutableListOf<Throwable>()
    private val resolver = object : ExceptionsResolver {
        override fun resolveException(exception: Throwable): BusinessException {
            resolverInputs += exception
            return resolved
        }
    }

    @Test
    fun `when execution succeeds then exact parameter and value survive without resolution`() = runBlocking {
        val inputs = mutableListOf<String>()
        val useCase = useCase(coroutineContext) { param ->
            inputs += param
            "answer for $param"
        }
        assertEquals("answer for tomato-42", useCase.execute("tomato-42").getOrThrow())
        assertEquals(listOf("tomato-42"), inputs)
        assertEquals(emptyList(), resolverInputs)
    }

    @Test
    fun `when execution throws ordinary exception then resolver receives original and supplies result`() = runBlocking {
        val failure = IllegalStateException("repository unavailable")
        val useCase = useCase(coroutineContext) { throw failure }
        assertSame(resolved, useCase.execute("request-17").exceptionOrNull())
        assertEquals(1, resolverInputs.size)
        assertFailureOrigin(failure, resolverInputs.single())
    }

    @Test
    fun `when execution is cancelled then cancellation escapes before resolver`() = runBlocking {
        val cancellation = CancellationException("request cancelled")
        val useCase = useCase(coroutineContext) { throw cancellation }
        assertFailureOrigin(cancellation, assertFailsWith<CancellationException> { useCase.execute("cancel-9") })
        assertEquals(emptyList(), resolverInputs)
    }

    @Test
    fun `when execution throws fatal error then error escapes before resolver`() = runBlocking {
        val fatal = Error("fatal execution failure")
        val useCase = useCase(coroutineContext) { throw fatal }
        assertFailureOrigin(fatal, assertFailsWith<Error> { useCase.execute("fatal-8") })
        assertEquals(emptyList(), resolverInputs)
    }

    @Test
    fun `when execution throws assertion error then assertion escapes before resolver`() = runBlocking {
        val fatal = AssertionError("broken invariant")
        val useCase = useCase(coroutineContext) { throw fatal }
        assertFailureOrigin(fatal, assertFailsWith<AssertionError> { useCase.execute("assertion-6") })
        assertEquals(emptyList(), resolverInputs)
    }

    private fun assertFailureOrigin(expected: Throwable, actual: Throwable) {
        assertEquals(expected::class, actual::class)
        assertEquals(expected.message, actual.message)
        // Coroutine stack-trace recovery may copy a throwable with the original as cause.
        assertSame(expected, actual.cause ?: actual)
    }

    @Test
    fun `when ordinary error arrives after cancellation then resolver and result are bypassed`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val useCase = useCase(Dispatchers.Default) {
            withContext(NonCancellable) {
                entered.complete(Unit)
                release.await()
                throw IllegalStateException("late ordinary failure")
            }
        }
        var returned = false
        var cancelled = false
        val operation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { useCase.execute("cancelled-request"); returned = true }
            catch (_: CancellationException) { cancelled = true }
        }
        entered.await(); operation.cancel(); release.complete(Unit); operation.join()
        assertTrue(cancelled)
        assertFalse(returned)
        assertEquals(emptyList(), resolverInputs)
    }

    private fun useCase(context: CoroutineContext, execute: suspend (String) -> String) =
        object : BaseUseCase<String, String>(context, resolver) {
            override suspend fun executeActual(param: String): String = execute(param)
        }
}
