package link.agroculturescare.web

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.SocketTimeoutException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeStringUtf8
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.di.webSearchModule
import link.agroculturescare.domain.exception.WebSearchException
import link.agroculturescare.domain.usecase.SearchWebUseCase
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.SerperConfig
import link.agroculturescare.web.model.WebSearchResult
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.*

/** Resolve the actual production source/repository/use-case/resolver bindings; replace only HTTP transport/config. */
internal class SearchWebUseCaseTest {
    @Test
    fun `when transport cannot connect then connection warning has no public request diagnostics`() = runBlocking {
        val original = IOException(diagnostic)
        withGraph(transportFailure = { original }) {
            assertFailure(ErrorKeys.CONNECTION).also { assertOrigin(original, assertNotNull(it.cause)) }
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `when Ktor request times out then timeout is not mislabeled as connection failure`() = runBlocking {
        withGraph(transportFailure = { HttpRequestTimeoutException(it) }) {
            assertFailure(ErrorKeys.TIMEOUT)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `when Ktor connection times out then timeout is not mislabeled as connection failure`() = runBlocking {
        withGraph(transportFailure = { ConnectTimeoutException(it) }) { assertFailure(ErrorKeys.TIMEOUT) }
    }

    @Test
    fun `when Ktor socket times out then timeout is not mislabeled as connection failure`() = runBlocking {
        withGraph(transportFailure = { SocketTimeoutException(it) }) { assertFailure(ErrorKeys.TIMEOUT) }
    }

    @Test
    fun `when Java socket times out then timeout warning preserves diagnostic cause only`() = runBlocking {
        val original = java.net.SocketTimeoutException(diagnostic)
        withGraph(transportFailure = { original }) {
            assertOrigin(original, assertNotNull(assertFailure(ErrorKeys.TIMEOUT).cause))
        }
    }

    @Test
    fun `when HTTP access is denied then authorization wins over malformed error body`() = runBlocking {
        listOf(401, 403).forEach { code ->
            withGraph(status = code, body = diagnostic) {
                val failure = assertFailure(ErrorKeys.AUTHORIZATION, code.toString())
                assertNull(failure.cause, "HTTP diagnostics must not be decoded or copied into presentation fields")
                assertEquals(1, requests.size)
            }
        }
    }

    @Test
    fun `when HTTP rate limits then valid empty body cannot turn failure into empty success`() = runBlocking {
        withGraph(status = 429, body = """{"shopping":[]}""") { assertFailure(ErrorKeys.RATE_LIMIT, "429") }
    }

    @Test
    fun `when HTTP service fails then server classification precedes response decoding`() = runBlocking {
        listOf(500, 502, 503, 599).forEach { code ->
            withGraph(status = code, body = diagnostic) { assertFailure(ErrorKeys.SERVICE, code.toString()) }
        }
    }

    @Test
    fun `when HTTP rejects request then response is not reported as no products`() = runBlocking {
        listOf(302, 400, 404, 422).forEach { code ->
            withGraph(status = code, body = """{"shopping":[]}""") { assertFailure(ErrorKeys.REQUEST_REJECTED, code.toString()) }
        }
    }

    @Test
    fun `when successful HTTP payload is malformed then invalid response is not empty success`() = runBlocking {
        listOf("<html>$diagnostic</html>", """{"shopping":"wrong-type"}""").forEach { body ->
            withGraph(body = body) {
                assertNotNull(assertFailure(ErrorKeys.INVALID_RESPONSE).cause)
                assertEquals(1, requests.size)
            }
        }
    }

    @Test
    fun `when successful HTTP object omits shopping then missing schema is not empty success`() = runBlocking {
        withGraph(body = "{}") {
            assertNotNull(assertFailure(ErrorKeys.INVALID_RESPONSE).cause)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `when successful HTTP contains only an error object then it is invalid response not no products`() = runBlocking {
        withGraph(body = """{"error":"$secret","message":"private backend diagnostic"}""") {
            assertNotNull(assertFailure(ErrorKeys.INVALID_RESPONSE).cause)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `when response stream disconnects after headers and partial JSON then failure remains connection not invalid response`() = runBlocking {
        verifyFailedResponseBody(IOException(diagnostic), ErrorKeys.CONNECTION)
    }

    @Test
    fun `when response stream times out after headers and partial JSON then failure remains timeout not invalid response`() = runBlocking {
        verifyFailedResponseBody(java.net.SocketTimeoutException(diagnostic), ErrorKeys.TIMEOUT)
    }

    @Test
    fun `when API key is blank then not configured warning prevents transport call`() = runBlocking {
        withGraph(apiKey = " \t ") {
            val failure = assertFailure(ErrorKeys.NOT_CONFIGURED)
            assertNull(failure.cause)
            assertEquals(emptyList(), requests)
        }
    }

    @Test
    fun `when search succeeds then DI preserves exact request and maps exact offer`() = runBlocking {
        withGraph(body = """{"shopping":[{"title":"Product A","link":"https://example.test/a","price":"42","source":"Shop B"}]}""") {
            assertEquals(listOf(WebSearchResult("Product A", "https://example.test/a", "Цена: 42. Магазин: Shop B")),
                useCase.execute(params).getOrThrow())
            val request = requests.single()
            assertEquals("https://google.serper.dev/shopping", request.url.toString())
            assertEquals(secret, request.headers["X-API-KEY"])
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val json = Json.parseToJsonElement(body)
            assertEquals(Json.parseToJsonElement("""{"q":"specific product query","gl":"ua","hl":"ru","tbs":"qdr:m"}"""), json)
        }
    }

    @Test
    fun `when legitimate successful search has no offers then exact empty success is retained`() = runBlocking {
        withGraph(body = """{"shopping":[]}""") {
            assertEquals(emptyList(), useCase.execute(params).getOrThrow())
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun `when transport is cancelled then original escapes instead of warning result`() = runBlocking {
        val original = CancellationException("search cancelled")
        withGraph(transportFailure = { original }) {
            assertOrigin(original, assertFailsWith<CancellationException> { useCase.execute(params) })
        }
    }

    @Test
    fun `when transport has fatal error then original escapes instead of warning result`() = runBlocking {
        val original = AssertionError("transport invariant")
        withGraph(transportFailure = { original }) {
            assertOrigin(original, assertFailsWith<Error> { useCase.execute(params) })
        }
    }

    private suspend fun withGraph(
        status: Int = 200,
        body: String = """{"shopping":[]}""",
        apiKey: String = secret,
        transportFailure: ((HttpRequestData) -> Throwable)? = null,
        responseChannel: ByteReadChannel? = null,
        responseStarted: (() -> Unit)? = null,
        block: suspend Graph.() -> Unit,
    ) {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            transportFailure?.let { throw it(request) }
            responseStarted?.invoke()
            respond(responseChannel ?: ByteReadChannel(body), HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine) {
            expectSuccess = true // Source must explicitly handle HTTP status even with the stricter client default.
            followRedirects = false
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        val application = koinApplication {
            modules(webSearchModule, module {
                single<HttpClient> { client }
                single { SerperConfig(apiKey = apiKey, gl = "ua", hl = "ru") }
            })
        }
        try {
            assertSame(client, application.koin.get<HttpClient>())
            Graph(application.koin.get(), requests).block()
        } finally {
            application.close()
            client.close()
        }
    }

    private suspend fun verifyFailedResponseBody(original: IOException, expectedKey: String) {
        val channel = ByteChannel(autoFlush = true)
        val responseStarted = CompletableDeferred<Unit>()
        try {
            withGraph(responseChannel = channel, responseStarted = { responseStarted.complete(Unit) }) {
                withTimeout(5_000) {
                    coroutineScope {
                        val pending = async { assertFailure(expectedKey) }
                        responseStarted.await()
                        channel.writeStringUtf8("{\"shopping\":[{\"title\":\"partial offer")
                        channel.flush()
                        assertFalse(pending.isCompleted, "An unfinished response must wait for its body rather than succeed with no offers")
                        channel.cancel(original)
                        val failure = pending.await()
                        var cause = assertNotNull(failure.cause)
                        val visited = mutableSetOf<Throwable>()
                        while (cause !== original && cause.cause != null && visited.add(cause)) cause = cause.cause!!
                        assertSame(original, cause, "Channel/stack-trace wrappers must retain the original transport diagnostic")
                        assertEquals(1, requests.size)
                    }
                }
            }
        } finally { channel.cancel(null) }
    }

    private class Graph(val useCase: SearchWebUseCase, val requests: List<HttpRequestData>) {
        suspend fun assertFailure(key: String, id: String? = null): WebSearchException {
            val failure = assertIs<WebSearchException>(useCase.execute(params).exceptionOrNull(), "Failure must never become empty success")
            assertIs<BusinessException.WarningException>(failure)
            val causeTypes = generateSequence(failure.cause) { it.cause }.take(8)
                .joinToString(" -> ") { it::class.qualifiedName.orEmpty() }
            assertEquals(key, failure.key, "Transport/decoder cause types: $causeTypes")
            assertEquals(id, failure.id)
            assertNull(failure.message, "No URL, API key, query or response diagnostics belong in public error text")
            assertFalse(failure.toString().contains(secret))
            assertFalse(failure.toString().contains("specific product query"))
            assertFalse(failure.toString().contains("google.serper.dev"))
            return failure
        }
    }

    private companion object {
        const val secret = "qa-secret-never-display"
        const val diagnostic = "POST https://google.serper.dev/shopping?query=specific product query X-API-KEY: qa-secret-never-display body=private"
        val params = SearchWebParams("specific product query", recency = "m", maxResults = 3)
        fun assertOrigin(expected: Throwable, actual: Throwable) {
            assertEquals(expected::class, actual::class)
            assertEquals(expected.message, actual.message)
            var current = actual
            val visited = mutableSetOf<Throwable>()
            while (current !== expected && current.cause != null && visited.add(current)) current = current.cause!!
            assertSame(expected, current, "Stack-trace recovery may copy the original but must retain it in the cause chain")
        }
    }
}
