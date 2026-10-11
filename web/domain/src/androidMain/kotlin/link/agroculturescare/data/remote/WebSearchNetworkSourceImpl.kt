package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import kotlinx.serialization.SerializationException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.domain.exception.WebSearchException
import link.agroculturescare.domain.exception.toWebSearchException
import link.agroculturescare.mapper.toDomain
import link.agroculturescare.remote.SerperShoppingRequest
import link.agroculturescare.remote.SerperShoppingResponse
import link.agroculturescare.web.model.SerperConfig
import link.agroculturescare.web.model.WebSearchResult

private val VALID_RECENCY_VALUES = setOf("d", "w", "m")
private const val SERPER_SHOPPING_URL = "https://google.serper.dev/shopping"

internal class WebSearchNetworkSourceImpl(private val httpClient: HttpClient, private val config: SerperConfig) : WebSearchNetworkSource {
    override suspend fun search(query: String, recency: String?, maxResults: Int): List<WebSearchResult> {
        require(query.isNotBlank()) { "Поисковый запрос (query) не должен быть пустым." }
        if (config.apiKey.isBlank()) throw WebSearchException(ErrorKeys.NOT_CONFIGURED)
        val response = httpClient.post(SERPER_SHOPPING_URL) {
            expectSuccess = false
            header("X-API-KEY", config.apiKey)
            contentType(ContentType.Application.Json)
            setBody(SerperShoppingRequest(q = query, gl = config.gl, hl = config.hl,
                tbs = "qdr:${recency?.takeIf { it in VALID_RECENCY_VALUES } ?: "w"}"))
        }
        if (!response.status.isSuccess()) throw response.status.value.toWebSearchException()
        val payload = try { response.body<SerperShoppingResponse>() }
        catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            if (failure is ContentConvertException || failure is SerializationException || failure is NoTransformationFoundException) {
                throw WebSearchException(ErrorKeys.INVALID_RESPONSE, failure)
            }
            // A connection/timeout failure while reading the body is still a transport failure.
            throw failure
        }
        return payload.toDomain(maxResults)
    }
}
