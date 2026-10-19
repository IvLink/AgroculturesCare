package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.serialization.json.*
import link.agroculturescare.core.error.*
import link.agroculturescare.greenhouse.model.*
import link.agroculturescare.mapper.toDomain

class SiteAccessNetworkSourceImpl(private val client: HttpClient, private val config: SiteApiConfig) : SiteAccessNetworkSource {
    private val json = Json { ignoreUnknownKeys = true }
    init {
        val url = Url(config.baseUrl)
        require(url.protocol.name == "https" || (url.protocol.name == "http" && url.host in setOf("127.0.0.1", "localhost", "[::1]")))
    }
    override suspend fun pair(code: String, installationId: String): SiteAccessBinding {
        val response = try {
            client.post("${config.baseUrl.trimEnd('/')}/api/v1/access/pair") {
                expectSuccess = false
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("code", code); put("installation_id", installationId) }.toString())
            }
        } catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            throw BusinessException.WarningException(null, key = ErrorKeys.CONNECTION)
        }
        val body = try { response.bodyAsText() } catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            throw BusinessException.WarningException(null, key = ErrorKeys.CONNECTION)
        }
        if (!response.status.isSuccess()) {
            val key = when (response.status.value) {
                400 -> SiteAccessErrorKeys.CODE
                429 -> SiteAccessErrorKeys.RATE_LIMIT
                in 500..599 -> ErrorKeys.SERVICE
                else -> ErrorKeys.REQUEST_REJECTED
            }
            throw BusinessException.WarningException(null, key = key)
        }
        return try { json.decodeFromString<SiteAccessPairResponse>(body).toDomain(installationId, config.zoneId) }
        catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            // Never retain a decoding exception containing a credential-bearing response body.
            throw BusinessException.WarningException(null, key = ErrorKeys.INVALID_RESPONSE)
        }
    }
}
