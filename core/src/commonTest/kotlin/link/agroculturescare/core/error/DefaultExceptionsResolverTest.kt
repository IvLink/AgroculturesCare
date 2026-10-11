package link.agroculturescare.core.error

import kotlinx.coroutines.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

internal class DefaultExceptionsResolverTest {
    private val resolver = DefaultExceptionsResolver()

    @Test
    fun `when unknown exception resolves then warning retains original cause and message`() {
        val original = IllegalStateException("unknown failure")
        val warning = assertIs<BusinessException.WarningException>(resolver.resolveException(original))
        assertSame(original, warning.cause)
        assertEquals("unknown failure", warning.message)
        assertNull(warning.id)
        assertNull(warning.key)
    }

    @Test
    fun `when known business exceptions resolve then identity and metadata are preserved`() {
        val cause = IllegalArgumentException("original cause")
        val known = listOf(
            BusinessException.BlockingException(cause, "blocking-id", "blocking-key", "blocking message"),
            BusinessException.WarningException(cause, "warning-id", "warning-key", "warning message"),
        )
        known.forEach { assertSame(it, resolver.resolveException(it)) }
    }

    @Test
    fun `when cancellation resolves then same cancellation is thrown`() {
        val original = CancellationException("cancelled")
        assertSame(original, assertFailsWith<CancellationException> { resolver.resolveException(original) })
    }

    @Test
    fun `when fatal errors resolve then each original escapes unchanged`() {
        listOf(Error("fatal"), AssertionError("invariant")).forEach { original ->
            assertSame(original, assertFailsWith<Error> { resolver.resolveException(original) })
        }
    }
}
