package link.agroculturescare.scan.domain.exception

import kotlinx.coroutines.CancellationException
import link.agroculturescare.core.error.BusinessException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

internal class ScanExceptionsResolverTest {
    private val resolver = ScanExceptionsResolver()

    @Test
    fun `when unknown scan failure resolves then leaf warning retains cause and message`() {
        val original = IllegalStateException("detector unavailable")
        val warning = assertIs<LeafDetectionFailedException>(resolver.resolveException(original))
        assertIs<BusinessException.WarningException>(warning)
        assertSame(original, warning.cause)
        assertEquals("detector unavailable", warning.message)
    }

    @Test
    fun `when known business exceptions resolve then identity and metadata survive`() {
        val cause = IllegalArgumentException("image invalid")
        val known = listOf(
            BusinessException.BlockingException(cause, "load-id", "load-key", "load message"),
            BusinessException.WarningException(cause, "scan-id", "scan-key", "scan message"),
            LeafDetectionFailedException(cause),
        )
        known.forEach { assertSame(it, resolver.resolveException(it)) }
    }

    @Test
    fun `when scan is cancelled then same cancellation escapes`() {
        val original = CancellationException("scan cancelled")
        assertSame(original, assertFailsWith<CancellationException> { resolver.resolveException(original) })
    }

    @Test
    fun `when scan has fatal error then each original escapes unchanged`() {
        listOf(Error("fatal detector failure"), AssertionError("detector invariant")).forEach { original ->
            assertSame(original, assertFailsWith<Error> { resolver.resolveException(original) })
        }
    }
}
