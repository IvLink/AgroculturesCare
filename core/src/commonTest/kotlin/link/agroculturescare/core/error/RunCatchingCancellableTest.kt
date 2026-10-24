package link.agroculturescare.core.error

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class RunCatchingCancellableTest {
    @Test
    fun `when operation succeeds then exact value and one invocation survive`() = runBlocking {
        var calls = 0
        assertEquals("frame-42", runCatchingCancellable { calls++; "frame-42" }.getOrThrow())
        assertEquals(1, calls)
    }

    @Test
    fun `when operation fails normally then original throwable is captured`() = runBlocking {
        val failure = IllegalStateException("offline")
        assertSame(failure, runCatchingCancellable<String> { throw failure }.exceptionOrNull())
    }

    @Test
    fun `when operation throws cancellation then it is never a Result failure`() = runBlocking {
        val cancellation = CancellationException("stop")
        assertSame(cancellation, assertFailsWith<CancellationException> { runCatchingCancellable { throw cancellation } })
    }

    @Test
    fun `when operation throws fatal then it is never a Result failure`() = runBlocking {
        val failure = AssertionError("fatal")
        assertSame(failure, assertFailsWith<AssertionError> { runCatchingCancellable { throw failure } })
    }

    @Test
    fun `when caller is already cancelled then operation never starts`() = runBlocking {
        var invoked = false
        var escaped = false
        val operation = launch(start = CoroutineStart.UNDISPATCHED) {
            coroutineContext.cancel()
            escaped = runCatching { runCatchingCancellable { invoked = true } }.exceptionOrNull() is CancellationException
        }
        operation.join()
        assertTrue(escaped)
        assertFalse(invoked)
        assertTrue(coroutineContext.isActive)
    }

    @Test
    fun `when dependency returns late after cancellation then no result escapes`() = runBlocking {
        assertLateOutcome { "old-frame" }
    }

    @Test
    fun `when dependency throws ordinary error after cancellation then no failure result escapes`() = runBlocking {
        assertLateOutcome { throw IllegalStateException("late-error") }
    }

    @Test
    fun `when fatal arrives after cancellation then fatal is not hidden by cancellation`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val fatal = AssertionError("fatal-after-cancel")
        var observed: Throwable? = null
        val operation = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                runCatchingCancellable {
                    withContext(NonCancellable) { entered.complete(Unit); release.await(); throw fatal }
                }
            } catch (failure: Throwable) { observed = failure }
        }
        entered.await(); operation.cancel(); release.complete(Unit); operation.join()
        val actual = checkNotNull(observed)
        assertEquals(fatal::class, actual::class)
        assertEquals(fatal.message, actual.message)
        // Coroutine stack-trace recovery may copy the throwable and retain its origin as cause.
        assertSame(fatal, actual.cause ?: actual)
    }

    private suspend fun assertLateOutcome(outcome: () -> String) = kotlinx.coroutines.coroutineScope {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var returned = false
        var cancelled = false
        val operation = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                runCatchingCancellable {
                    withContext(NonCancellable) { entered.complete(Unit); release.await(); outcome() }
                }
                returned = true
            } catch (_: CancellationException) { cancelled = true }
        }
        entered.await(); operation.cancel(); release.complete(Unit); operation.join()
        assertTrue(cancelled)
        assertFalse(returned)
        assertTrue(coroutineContext.isActive)
    }
}
