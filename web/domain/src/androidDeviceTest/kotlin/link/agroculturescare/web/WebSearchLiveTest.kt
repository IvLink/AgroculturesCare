package link.agroculturescare.web

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import link.agroculturescare.web.data.repository.WebSearchRepositoryImpl
import link.agroculturescare.web.model.SerperConfig
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Живой прогон против реального Serper API (не мок, см. WebSearchRepositoryTest в
 * androidHostTest для offline-проверок маппинга/валидации). Требует реальный ключ:
 *
 * adb shell am instrument -w -e serperApiKey <ключ> -e class \
 *   link.agroculturescare.web.WebSearchLiveTest \
 *   link.agroculturescare.web.domain.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Не гоняется в обычном testAndroidHostTest/CI — сеть и реальный оплачиваемый API-лимит.
 */
@RunWith(AndroidJUnit4::class)
class WebSearchLiveTest {

    @Test
    fun findsRealShoppingResultsForFungicideQuery() = runBlocking {
        val apiKey = InstrumentationRegistry.getArguments().getString("serperApiKey")
        assumeTrue("Живой тест выполняется только с -e serperApiKey <ключ>", !apiKey.isNullOrBlank())

        val client = HttpClient(CIO) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; explicitNulls = false })
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000L
                connectTimeoutMillis = 5_000L
                socketTimeoutMillis = 15_000L
            }
        }
        val repository = WebSearchRepositoryImpl(client, SerperConfig(apiKey = apiKey.orEmpty()))

        val results = repository.search(query = "фунгицид фитофтороз купить", recency = null, maxResults = 5)

        assertTrue(results.isNotEmpty(), "Ожидали хотя бы один результат от реального Serper API")
        results.forEach { result ->
            assertFalse(result.title.isBlank(), "Пустой title у результата: $result")
            assertTrue(
                result.url.startsWith("http"),
                "Ожидали настоящую ссылку в url, получили: ${result.url}"
            )
        }

        println("========== LIVE WEB SEARCH RESULTS ==========")
        results.forEachIndexed { index, result ->
            println("[${index + 1}] ${result.title}")
            println("    ${result.snippet}")
            println("    ${result.url}")
        }
    }
}
