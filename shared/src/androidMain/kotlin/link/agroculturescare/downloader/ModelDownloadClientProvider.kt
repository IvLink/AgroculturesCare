package link.agroculturescare.downloader

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import link.agroculturescare.core.android.resources.ResourceOwner

internal class ModelDownloadClientProvider(private val resources: ResourceOwner) {
    fun create() = resources.own(HttpClient(CIO) {
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
        }
    }) { it.close() }
}
