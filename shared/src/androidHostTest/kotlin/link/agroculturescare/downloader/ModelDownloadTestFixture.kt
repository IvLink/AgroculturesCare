package link.agroculturescare.downloader

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import java.io.File
import java.security.MessageDigest

internal class ModelDownloadTestFixture(val directory: File) {
    val payload = "model-content-123456".toByteArray()
    val file = ModelFile("nested/model.bin", payload.size.toLong(), sha(payload))
    val manifest = ModelManifest(3, "https://models.example.test/assets", listOf(file))
    val json = """{"version":3,"base_url":"https://models.example.test/assets","files":[{"key":"nested/model.bin","size":${file.size},"sha256":"${file.sha256}"}]}"""
    val target get() = File(directory, file.key)
    val part get() = File(directory, "${file.key}.part")
    val cache get() = File(directory, "model-manifest.json")

    fun writePart(bytes: ByteArray) { requireNotNull(part.parentFile).mkdirs(); part.writeBytes(bytes) }
    fun writeTarget(bytes: ByteArray = payload) { requireNotNull(target.parentFile).mkdirs(); target.writeBytes(bytes) }

    suspend fun withClient(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData, block: suspend (HttpClient) -> Unit) {
        val client = HttpClient(MockEngine(handler)) { install(HttpTimeout) }
        try { block(client) } finally { client.close() }
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
