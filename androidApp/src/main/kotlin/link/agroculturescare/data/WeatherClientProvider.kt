package link.agroculturescare.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import link.agroculturescare.core.android.resources.ResourceOwner

internal class WeatherClientProvider(private val resources: ResourceOwner) {
    fun create() = resources.own(HttpClient(CIO) {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 20_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
        }
    }) { it.close() }
}
