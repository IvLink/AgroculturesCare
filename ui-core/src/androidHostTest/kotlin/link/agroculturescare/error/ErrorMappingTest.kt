package link.agroculturescare.error

import kotlinx.coroutines.CancellationException
import link.agroculturescare.core.error.BusinessException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

internal class ErrorMappingTest {
    private val cause = IllegalStateException("repository cause")
    private val blocking = BusinessException.BlockingException(cause, "block-id", "block-key", "blocking message")
    private val warning = BusinessException.WarningException(cause, "warn-id", "warn-key", "warning message")

    @Test
    fun `when business failures map then severity and all presentation metadata survive`() {
        assertEquals(UIError.Blocking("blocking message", "block-id", "block-key"), blocking.toUIError("fallback"))
        assertEquals(UIError.Warning("warning message", "warn-id", "warn-key"), warning.toUIError("fallback"))
        assertSame(cause, blocking.cause)
        assertSame(cause, warning.cause)
    }

    @Test
    fun `when unknown failure maps then warning uses original nonblank message without metadata`() {
        assertEquals(UIError.Warning("network failed"), IllegalArgumentException("network failed").toUIError("fallback"))
    }

    @Test
    fun `when message is absent or blank then supplied fallback and metadata survive`() {
        listOf(null, "", " \t\n").forEach { message ->
            val failure = BusinessException.WarningException(cause, "fallback-id", "fallback-key", message)
            assertEquals(UIError.Warning("try again", "fallback-id", "fallback-key"), failure.toUIError("try again"))
        }
        assertEquals(UIError.Warning(""), IllegalStateException().toUIError())
    }

    @Test
    fun `when mandatory failure maps then warnings and unknown failures become blocking`() {
        assertEquals(UIError.Blocking("warning message", "warn-id", "warn-key"), warning.asBlockingUIError())
        assertEquals(UIError.Blocking("missing model"), IllegalStateException().asBlockingUIError("missing model"))
        assertEquals(UIError.Blocking("blocking message", "block-id", "block-key"), blocking.asBlockingUIError())
    }

    @Test
    fun `when blocking UI failure is downgraded then warning keeps all metadata`() {
        assertEquals(UIError.Warning("blocking message", "block-id", "block-key"), blocking.toUIError().asWarning())
        assertEquals(UIError.Warning("warning message", "warn-id", "warn-key"), warning.toUIError().asWarning())
    }

    @Test
    fun `when initial load has no payload then unknown is blocking and known warning stays warning`() {
        assertEquals(UIError.Blocking("initial load"), IllegalStateException("initial load").toLoadUIError(false))
        assertEquals(UIError.Blocking("blocking message", "block-id", "block-key"), blocking.toLoadUIError(false))
        assertEquals(UIError.Warning("warning message", "warn-id", "warn-key"), warning.toLoadUIError(false))
    }

    @Test
    fun `when valid payload exists then all refresh failures become metadata preserving warnings`() {
        assertEquals(UIError.Warning("refresh failed"), IllegalStateException("refresh failed").toLoadUIError(true))
        assertEquals(UIError.Warning("blocking message", "block-id", "block-key"), blocking.toLoadUIError(true))
        assertEquals(UIError.Warning("warning message", "warn-id", "warn-key"), warning.toLoadUIError(true))
        assertEquals(UIError.Warning("refresh fallback"), IllegalStateException().toLoadUIError(true, "refresh fallback"))
    }

    @Test
    fun `when cancellation reaches any throwable mapper then same cancellation escapes`() {
        val original = CancellationException("cancelled")
        mappings.forEach { mapping ->
            assertSame(original, assertFailsWith<CancellationException> { mapping(original) })
        }
    }

    @Test
    fun `when fatal errors reach any throwable mapper then each original escapes`() {
        listOf(Error("fatal"), AssertionError("invariant")).forEach { original ->
            mappings.forEach { mapping -> assertSame(original, assertFailsWith<Error> { mapping(original) }) }
        }
    }

    private val mappings: List<(Throwable) -> UIError> = listOf(
        { it.toUIError("fallback") },
        { it.asBlockingUIError("fallback") },
        { it.toLoadUIError(false, "fallback") },
        { it.toLoadUIError(true, "fallback") },
    )
}
