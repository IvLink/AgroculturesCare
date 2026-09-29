package link.agroculturescare.web

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.web.di.webSearchModule
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.SerperConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Эмуляторный DI/HTTP smoke без реального ключа и без запроса в Serper. */
@RunWith(AndroidJUnit4::class)
class WebSearchRepositoryDeviceTest {
    @Test
    fun webModuleExecutesUseCaseThroughMockShoppingClient() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val client = HttpClient(MockEngine { request ->
            requests += request
            respond(
                content = ByteReadChannel("""{"shopping":[{"title":"Ревус Топ","link":"https://example.org/revus","price":"45 грн"}]}"""),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            val graph = koinApplication {
                modules(coreModule, webSearchModule, module {
                    single { SerperConfig(apiKey = "emulator-only") }
                    // Тот же модуль/UseCase, но без сетевого CIO в этом тесте.
                    single<HttpClient> { client }
                })
            }.koin
            val result = graph.get<SearchWebUseCase>()
                .execute(SearchWebParams(query = "фунгицид фитофтороз купить"))
                .getOrThrow()

            assertEquals("Ревус Топ", result.single().title)
            assertEquals("Цена: 45 грн", result.single().snippet)
            assertEquals("/shopping", requests.single().url.encodedPath)
            assertEquals("emulator-only", requests.single().headers["X-API-KEY"])
            assertTrue(requests.single().url.host.contains("serper.dev"))
        } finally {
            client.close()
        }
    }
}
