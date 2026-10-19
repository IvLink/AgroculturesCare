package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.request
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.serialization.json.*
import link.agroculturescare.core.error.*
import link.agroculturescare.greenhouse.model.*
import link.agroculturescare.mapper.toDomain
import link.agroculturescare.domain.SiteAccessCredentialProvider

class PushNetworkSourceImpl(private val client: HttpClient, private val config: SiteApiConfig,
    private val access: SiteAccessCredentialProvider? = null) : PushNetworkSource {
    private val json = Json { ignoreUnknownKeys = true }
    init {
        val url = Url(config.baseUrl)
        require(url.protocol.name == "https" || url.host in setOf("127.0.0.1", "localhost", "[::1]")) { "Push pairing needs HTTPS or USB loopback" }
    }
    override suspend fun pair(code: String, installationId: String, fid: String): PushBinding {
        val body = call("pair", HttpMethod.Post, buildJsonObject {
            put("code", code); put("installation_id", installationId); put("fid", fid)
        })
        return try { json.decodeFromString<PushPairResponse>(body).toDomain(installationId, config.zoneId) }
        catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            throw BusinessException.WarningException(null, key = ErrorKeys.INVALID_RESPONSE)
        }
    }
    override suspend fun register(credential: String, fid: String) { acknowledge(call("registration", HttpMethod.Put, buildJsonObject { put("fid", fid) }, credential)) }
    override suspend fun disable(credential: String) { acknowledge(call("registration", HttpMethod.Delete, credential = credential)) }
    private fun acknowledge(body: String) {
        try { require(json.parseToJsonElement(body).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true) }
        catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            throw BusinessException.WarningException(null, key = ErrorKeys.INVALID_RESPONSE)
        }
    }
    private suspend fun call(path: String, method: HttpMethod, payload: JsonObject? = null, credential: String? = null): String {
        val authenticated = access?.credential() ?: credential
        val response = try {
            client.request("${config.baseUrl.trimEnd('/')}/api/v1/push/$path") {
                this.method = method
                expectSuccess = false
                authenticated?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                if (payload != null) { contentType(ContentType.Application.Json); setBody(payload.toString()) }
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
            if (response.status.value == 401 && access != null && authenticated != null) {
                access.rejected(authenticated)
                throw BusinessException.WarningException(null, key = PushErrorKeys.INVALID_BINDING)
            }
            val code = try { json.parseToJsonElement(body).jsonObject["detail"]?.jsonObject?.get("code")?.jsonPrimitive?.content }
                catch (failure: Exception) { failure.rethrowIfUnrecoverable(); null }
            val key = when (code) {
                "invalid_pairing_code" -> PushErrorKeys.PAIRING_CODE
                "pairing_rate_limit" -> PushErrorKeys.RATE_LIMIT
                "invalid_binding" -> PushErrorKeys.INVALID_BINDING
                "push_not_configured" -> PushErrorKeys.NOT_CONFIGURED
                else -> if (response.status.value >= 500) ErrorKeys.SERVICE else ErrorKeys.REQUEST_REJECTED
            }
            throw BusinessException.WarningException(null, key = key)
        }
        return body
    }
}
