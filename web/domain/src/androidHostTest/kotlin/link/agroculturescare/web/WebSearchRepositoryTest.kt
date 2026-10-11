package link.agroculturescare

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.content.OutgoingContent
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import link.agroculturescare.data.repository.WebSearchRepositoryImpl
import link.agroculturescare.web.model.SerperConfig
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.domain.exception.WebSearchException

private const val SHOPPING_RESPONSE_TEMPLATE = """
{
  "shopping": [
    {"title": "Карбіон", "link": "https://example.com/karbion", "source": "GardenTime", "price": "45 грн"},
    {"title": "Ревус Топ", "link": "https://example.com/revus", "source": null, "price": "120 грн"},
    {"title": "Вальтер", "link": "https://example.com/valter", "source": "Agromarket", "price": null},
    {"title": "Курзат Р", "link": "https://example.com/kurzat", "source": null, "price": null}
  ]
}
"""

private fun requestBodyText(request: HttpRequestData): String =
    (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()

private fun repositoryWith(
    responseBody: String = SHOPPING_RESPONSE_TEMPLATE,
    apiKey: String = "test-key",
    captured: MutableList<HttpRequestData> = mutableListOf()
): WebSearchRepositoryImpl {
    val engine = MockEngine { request ->
        captured += request
        respond(
            content = ByteReadChannel(responseBody),
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, "application/json")
        )
    }
    val client = HttpClient(engine) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false })
        }
    }
    return WebSearchRepositoryImpl(client, SerperConfig(apiKey = apiKey))
}

class WebSearchRepositoryTest {

    @Test
    fun mapsShoppingResultsWithPriceAndSourceCombinations() = runBlocking {
        val results = repositoryWith().search(query = "фунгицид фитофтороз купить", recency = null, maxResults = 5)

        assertEquals(4, results.size)
        assertEquals("Карбіон", results[0].title)
        assertEquals("https://example.com/karbion", results[0].url)
        assertEquals("Цена: 45 грн. Магазин: GardenTime", results[0].snippet)
        assertEquals("Цена: 120 грн", results[1].snippet)
        assertEquals("Магазин: Agromarket", results[2].snippet)
        assertEquals("", results[3].snippet)
    }

    @Test
    fun limitsResultsToMaxResults() = runBlocking {
        val results = repositoryWith().search(query = "фунгицид купить", recency = null, maxResults = 2)

        assertEquals(2, results.size)
    }

    @Test
    fun returnsEmptyListWhenNoShoppingResults() = runBlocking {
        val results = repositoryWith(responseBody = """{"shopping": []}""")
            .search(query = "несуществующий товар", recency = null, maxResults = 5)

        assertTrue(results.isEmpty())
    }

    @Test
    fun sendsApiKeyHeader() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        repositoryWith(apiKey = "secret-123", captured = captured)
            .search(query = "фунгицид купить", recency = null, maxResults = 5)

        assertEquals("secret-123", captured.single().headers["X-API-KEY"])
    }

    @Test
    fun fallsBackToWeeklyRecencyWhenUnknown() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        repositoryWith(captured = captured).search(query = "фунгицид купить", recency = "unknown", maxResults = 5)

        assertTrue(requestBodyText(captured.single()).contains("qdr:w"))
    }

    @Test
    fun passesThroughValidRecency() = runBlocking {
        val captured = mutableListOf<HttpRequestData>()
        repositoryWith(captured = captured).search(query = "фунгицид купить", recency = "d", maxResults = 5)

        assertTrue(requestBodyText(captured.single()).contains("qdr:d"))
    }

    @Test
    fun failsOnBlankQuery() {
        runBlocking {
            assertFailsWith<IllegalArgumentException> {
                repositoryWith().search(query = "  ", recency = null, maxResults = 5)
            }
        }
    }

    @Test
    fun failsOnBlankApiKey() {
        runBlocking {
            val captured = mutableListOf<HttpRequestData>()
            val failure = assertFailsWith<WebSearchException> {
                repositoryWith(apiKey = "", captured = captured).search(query = "фунгицид купить", recency = null, maxResults = 5)
            }
            assertEquals(ErrorKeys.NOT_CONFIGURED, failure.key)
            assertNull(failure.message)
            assertNull(failure.id)
            assertNull(failure.cause)
            assertEquals(emptyList(), captured)
        }
    }
}
