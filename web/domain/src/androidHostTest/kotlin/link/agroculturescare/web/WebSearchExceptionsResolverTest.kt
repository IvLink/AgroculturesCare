package link.agroculturescare.web

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.domain.exception.WebSearchException
import link.agroculturescare.domain.exception.WebSearchExceptionsResolver
import kotlin.test.*

internal class WebSearchExceptionsResolverTest {
    private val resolver = WebSearchExceptionsResolver()

    @Test
    fun `when Ktor response exception resolves then HTTP keys and code survive without response diagnostic text`() = runBlocking {
        val cases = mapOf(401 to ErrorKeys.AUTHORIZATION, 403 to ErrorKeys.AUTHORIZATION,
            429 to ErrorKeys.RATE_LIMIT, 503 to ErrorKeys.SERVICE, 404 to ErrorKeys.REQUEST_REJECTED)
        cases.forEach { (code, key) ->
            val client = HttpClient(MockEngine { respond("private error body", HttpStatusCode.fromValue(code)) }) { expectSuccess = false }
            try {
                val response = client.get("https://example.test/private-query")
                val original = ResponseException(response, "private response with API-KEY qa-secret")
                val failure = assertIs<WebSearchException>(resolver.resolveException(original))
                assertEquals(key, failure.key)
                assertEquals(code.toString(), failure.id)
                assertNull(failure.message)
                assertSame(original, failure.cause)
            } finally { client.close() }
        }
    }

    @Test
    fun `when known business exceptions resolve then original severity metadata and cause are not changed`() {
        val cause = IllegalStateException("known cause")
        listOf(
            WebSearchException(ErrorKeys.RATE_LIMIT, cause, 429),
            BusinessException.WarningException(cause, "known-id", "known-key", "known warning"),
            BusinessException.BlockingException(cause, "block-id", "block-key", "known blocker"),
        ).forEach { assertSame(it, resolver.resolveException(it)) }
    }

    @Test
    fun `when unknown nontransport failure resolves then default warning preserves cause rather than inventing network key`() {
        val original = IllegalArgumentException("business validation")
        val failure = assertIs<BusinessException.WarningException>(resolver.resolveException(original))
        assertNull(failure.key)
        assertNull(failure.id)
        assertEquals("business validation", failure.message)
        assertSame(original, failure.cause)
    }

    @Test
    fun `when cancellation resolves then same cancellation escapes`() {
        val original = CancellationException("cancel search")
        assertSame(original, assertFailsWith<CancellationException> { resolver.resolveException(original) })
    }

    @Test
    fun `when fatal errors resolve then same originals escape`() {
        listOf(Error("fatal"), AssertionError("invariant")).forEach { original ->
            assertSame(original, assertFailsWith<Error> { resolver.resolveException(original) })
        }
    }
}
