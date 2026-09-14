package link.agroculturescare.web.data.repository

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import link.agroculturescare.web.domain.repository.WebSearchRepository
import link.agroculturescare.web.model.SerperConfig
import link.agroculturescare.web.model.WebSearchResult
import link.agroculturescare.web.remote.SerperShoppingRequest
import link.agroculturescare.web.remote.SerperShoppingResponse

private val VALID_RECENCY_VALUES = setOf("d", "w", "m")
private const val DEFAULT_RECENCY = "w"

/*
 * /shopping, а не /search: для сценариев этого репозитория (цена/наличие/где купить) обычный
 * органический поиск даёт в основном блоги/соцсети (см. историю MiniRAG — 40/40 релевантных
 * результатов на /shopping против почти пустой/мусорной выдачи на /search).
 */
private const val SERPER_SHOPPING_URL = "https://google.serper.dev/shopping"

class WebSearchRepositoryImpl(
    private val httpClient: HttpClient,
    private val config: SerperConfig
) : WebSearchRepository {

    override suspend fun search(query: String, recency: String?, maxResults: Int): List<WebSearchResult> {
        require(query.isNotBlank()) { "Поисковый запрос (query) не должен быть пустым." }
        require(config.apiKey.isNotBlank()) {
            "SERPER_API_KEY не задан — веб-поиск недоступен (см. local.properties)."
        }

        val effectiveRecency = recency?.takeIf { it in VALID_RECENCY_VALUES } ?: DEFAULT_RECENCY

        val response = httpClient.post(SERPER_SHOPPING_URL) {
            header("X-API-KEY", config.apiKey)
            contentType(ContentType.Application.Json)
            setBody(
                SerperShoppingRequest(
                    q = query,
                    gl = config.gl,
                    hl = config.hl,
                    tbs = "qdr:$effectiveRecency"
                )
            )
        }.body<SerperShoppingResponse>()

        return response.shopping
            .take(maxResults)
            .map {
                WebSearchResult(
                    title = it.title,
                    url = it.link,
                    /*
                     * trimEnd('.') — каталог отдаёт цену и с точкой на конце («22,00 грн.»), и без
                     * неё; склейка через ". " давала «22,00 грн.. Магазин».
                     */
                    snippet = listOfNotNull(
                        it.price?.let { price -> "Цена: ${price.trim().trimEnd('.')}" },
                        it.source?.let { source -> "Магазин: $source" }
                    ).joinToString(". ")
                )
            }
    }
}
