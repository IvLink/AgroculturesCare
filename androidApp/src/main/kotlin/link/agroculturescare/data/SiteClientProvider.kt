package link.agroculturescare.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import link.agroculturescare.core.android.resources.ResourceOwner

internal class SiteClientProvider(private val resources: ResourceOwner) {
    fun create() = resources.own(HttpClient(CIO) {
        followRedirects = false // Never forward device credentials or pairing bodies through redirects.
        install(HttpTimeout) { requestTimeoutMillis = 10_000; connectTimeoutMillis = 3_000; socketTimeoutMillis = 10_000 }
    }) { it.close() }
}
