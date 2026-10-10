package link.agroculturescare.downloader.di

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import link.agroculturescare.downloader.ModelDownloadManager
import link.agroculturescare.downloader.ModelDownloader
import link.agroculturescare.downloader.ModelManifestSource
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose

val modelDownloadModule = module {
    single(named<ModelManifestSource>()) {
        HttpClient(CIO) {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
            }
        }
    } onClose { it?.close() }
    single { ModelManifestSource(get(named<ModelManifestSource>())) }
    single { ModelDownloader(get(named<ModelManifestSource>())) }
    single { ModelDownloadManager(androidContext().filesDir, get(), get()) }
}
