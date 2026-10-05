package link.agroculturescare.monitor.domain

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.HttpStatusCode
import link.agroculturescare.monitor.model.Detection

/**
 * Real HTTP client for the Raspberry Pi monitoring API.
 */
class HttpMonitorApi(
    private val client: HttpClient,
    private val baseUrl: String
) : MonitorApi {

    override suspend fun getDetections(limit: Int): List<Detection> {
        val response = client.get("$baseUrl/api/detections") {
            parameter("limit", limit)
        }
        return if (response.status == HttpStatusCode.OK) response.body() else emptyList()
    }

    override suspend fun getDetection(id: String): Detection? {
        val response = client.get("$baseUrl/api/detections/$id")
        return if (response.status == HttpStatusCode.OK) response.body() else null
    }
}
