package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.core.error.rethrowIfUnrecoverable
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.SiteAccessCredentialProvider
import link.agroculturescare.greenhouse.model.SiteAccessErrorKeys
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import link.agroculturescare.domain.exception.SiteTelemetryException
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot
import link.agroculturescare.greenhouse.model.SiteApiConfig
import link.agroculturescare.mapper.toDomain

class SiteNetworkSourceImpl(private val client: HttpClient, private val config: SiteApiConfig,
    private val clockProvider: GreenhouseClockProvider, private val access: SiteAccessCredentialProvider? = null) : GreenhouseSource {
    private val json = Json { ignoreUnknownKeys = true }
    init {
        val url = Url(config.baseUrl)
        require(url.protocol.name == "https" || (url.protocol.name == "http" &&
            (access == null || url.host in setOf("127.0.0.1", "localhost", "[::1]"))))
        require(config.zoneId.matches(Regex("[A-Za-z0-9_-]+")))
    }
    override suspend fun load(scenario: GreenhouseScenario, period: GreenhouseHistoryPeriod): GreenhouseSnapshot {
        val credential = access?.credential()
        // Scenarios are controlled on the PC; the Android demo selector is not sent to the API.
        val response = try {
            client.get("${config.baseUrl.trimEnd('/')}/api/v1/zones/${config.zoneId}/snapshot") {
                expectSuccess = false
                credential?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                parameter("hours", period.hours)
            }
        } catch (failure: Exception) { throw transportFailure(failure) }
        if (response.status.value == 401) {
            if (credential != null) access?.rejected(credential)
            throw SiteTelemetryException(SiteAccessErrorKeys.REQUIRED)
        }
        if (!response.status.isSuccess()) throw SiteTelemetryException(
            if (response.status.value in 500..599) ErrorKeys.SERVICE else ErrorKeys.REQUEST_REJECTED,
            statusCode = response.status.value)
        val body = try { response.bodyAsText() } catch (failure: Exception) { throw transportFailure(failure) }
        return try { json.decodeFromString<SiteSnapshotResponse>(body).toDomain(config.zoneId, clockProvider.now(), period, config.source, config.boardId) }
        catch (failure: Exception) {
            failure.rethrowIfUnrecoverable()
            throw SiteTelemetryException(ErrorKeys.INVALID_RESPONSE, failure)
        }
    }
    private fun transportFailure(failure: Exception): SiteTelemetryException {
        val causes = mutableListOf<Throwable>()
        var current: Throwable? = failure
        while (current != null && causes.none { it === current }) {
            current.rethrowIfUnrecoverable()
            causes += current
            current = current.cause
        }
        val timeout = causes.any { it is HttpRequestTimeoutException || it is ConnectTimeoutException || it is SocketTimeoutException }
        return SiteTelemetryException(if (timeout) ErrorKeys.TIMEOUT else ErrorKeys.CONNECTION, failure)
    }
}
