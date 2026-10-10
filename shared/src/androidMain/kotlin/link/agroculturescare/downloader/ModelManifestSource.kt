package link.agroculturescare.downloader

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import java.io.IOException
import kotlinx.serialization.json.Json

class ModelManifestSource(
    private val client: HttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun fetch(url: String): ModelManifest {
        val response = client.get(url) { timeout { requestTimeoutMillis = 15_000 } }
        if (response.status != HttpStatusCode.OK) throw IOException("Manifest HTTP ${response.status.value}")
        return decode(response.bodyAsText())
    }

    fun decode(text: String): ModelManifest = json.decodeFromString<ModelManifest>(text).also { it.validate() }
    fun encode(manifest: ModelManifest): String = json.encodeToString(manifest)
}
