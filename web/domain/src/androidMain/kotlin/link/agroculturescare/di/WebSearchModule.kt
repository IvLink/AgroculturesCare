package link.agroculturescare.di

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import link.agroculturescare.data.repository.WebSearchRepositoryImpl
import link.agroculturescare.domain.usecase.SearchWebUseCase
import link.agroculturescare.data.remote.WebSearchNetworkSource
import link.agroculturescare.data.remote.WebSearchNetworkSourceImpl
import link.agroculturescare.domain.exception.WebSearchExceptionsResolver
import org.koin.dsl.module

/**
 * SerperConfig (apiKey/gl/hl) регистрируется НЕ здесь, а в androidApp — только там есть доступ
 * к BuildConfig/local.properties, откуда приходит секрет. Этот модуль просто требует его через
 * get() и падает при старте графа, если androidApp его не предоставил.
 */
val webSearchModule = module {
    single { createSerperHttpClient() }
    factory<WebSearchNetworkSource> { WebSearchNetworkSourceImpl(get(), get()) }
    factory { WebSearchRepositoryImpl(get<WebSearchNetworkSource>()) }
    factory {
        SearchWebUseCase(
            repository = get(),
            context = Dispatchers.Default,
            resolver = WebSearchExceptionsResolver()
        )
    }
}

private fun createSerperHttpClient(): HttpClient = HttpClient(CIO) {
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; explicitNulls = false })
    }
    install(HttpTimeout) {
        requestTimeoutMillis = 15_000L
        connectTimeoutMillis = 3_000L
        socketTimeoutMillis = 15_000L
    }
}
