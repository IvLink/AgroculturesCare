package link.agroculturescare.downloader.di

import link.agroculturescare.downloader.ModelDownloadManager
import link.agroculturescare.downloader.ModelDownloader
import link.agroculturescare.downloader.ModelManifestSource
import link.agroculturescare.downloader.ModelDownloadClientProvider
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

val modelDownloadModule = module {
    factory { ModelDownloadClientProvider(get()) }
    single(named<ModelManifestSource>()) { get<ModelDownloadClientProvider>().create() }
    single { ModelManifestSource(get(named<ModelManifestSource>())) }
    single { ModelDownloader(get(named<ModelManifestSource>())) }
    single { ModelDownloadManager(androidContext().filesDir, get(), get()) }
}
