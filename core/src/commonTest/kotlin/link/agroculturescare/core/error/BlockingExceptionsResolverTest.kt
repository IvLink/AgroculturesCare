package link.agroculturescare.core.error

import kotlinx.coroutines.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

internal class BlockingExceptionsResolverTest {
    private val resolver = BlockingExceptionsResolver()

    @Test
    fun `when unknown exception resolves then blocking failure retains cause and message`() {
        val original = IllegalStateException("initial load unavailable")
        val blocking = assertIs<BusinessException.BlockingException>(resolver.resolveException(original))
        assertSame(original, blocking.cause)
        assertEquals("initial load unavailable", blocking.message)
        assertNull(blocking.id)
        assertNull(blocking.key)
    }

    @Test
    fun `when known business exceptions resolve then even warnings retain identity and metadata`() {
        val cause = IllegalArgumentException("original cause")
        val known = listOf(
            BusinessException.BlockingException(cause, "blocking-id", "blocking-key", "blocking message"),
            BusinessException.WarningException(cause, "warning-id", "warning-key", "warning message"),
        )
        known.forEach { assertSame(it, resolver.resolveException(it)) }
    }

    @Test
    fun `when cancellation resolves then same cancellation is thrown`() {
        val original = CancellationException("cancelled initial load")
        assertSame(original, assertFailsWith<CancellationException> { resolver.resolveException(original) })
    }

    @Test
    fun `when fatal errors resolve then each original escapes unchanged`() {
        listOf(Error("fatal"), AssertionError("invariant")).forEach { original ->
            assertSame(original, assertFailsWith<Error> { resolver.resolveException(original) })
        }
    }
}
