package link.agroculturescare.core.error

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class HandleCancellableTest {
    @Test
    fun `when operation succeeds then only exact success is delivered`() = runBlocking {
        val delivered = mutableListOf<String>()
        handleCancellable({ "new-frame" }, { delivered += it }, { error("Unexpected failure") })
        assertEquals(listOf("new-frame"), delivered)
    }

    @Test
    fun `when operation fails then only original failure is delivered`() = runBlocking {
        val failure = IllegalStateException("load")
        var observed: Throwable? = null
        handleCancellable<String>({ throw failure }, { error("Unexpected success") }, { observed = it })
        assertSame(failure, observed)
    }

    @Test
    fun `when success mapper fails normally then original mapper error is delivered`() = runBlocking {
        val failure = IllegalArgumentException("mapper")
        var observed: Throwable? = null
        handleCancellable({ "frame" }, { throw failure }, { observed = it })
        assertSame(failure, observed)
    }

    @Test
    fun `when cancelled dependency returns late then neither mapper nor error handler is invoked`() = runBlocking {
        assertNoLateDelivery { "late-frame" }
    }

    @Test
    fun `when cancelled dependency throws late then neither mapper nor error handler is invoked`() = runBlocking {
        assertNoLateDelivery { throw IllegalStateException("late-failure") }
    }

    @Test
    fun `when mapper throws fatal then it is not presented as recoverable error`() = runBlocking {
        val failure = AssertionError("fatal mapper")
        var observed: Throwable? = null
        var handled = false
        try { handleCancellable({ "frame" }, { throw failure }, { handled = true }) }
        catch (fatal: AssertionError) { observed = fatal }
        assertSame(failure, observed)
        assertEquals(false, handled)
    }

    private suspend fun assertNoLateDelivery(outcome: () -> String) = kotlinx.coroutines.coroutineScope {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delivered = mutableListOf<String>()
        var escaped = false
        val operation = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                handleCancellable(
                    operation = { withContext(NonCancellable) { entered.complete(Unit); release.await(); outcome() } },
                    onSuccess = { delivered += it },
                    onFailure = { delivered += "error" },
                )
            } catch (_: CancellationException) { escaped = true }
        }
        entered.await(); operation.cancel(); release.complete(Unit); operation.join()
        assertTrue(escaped)
        assertEquals(emptyList(), delivered)
    }
}
