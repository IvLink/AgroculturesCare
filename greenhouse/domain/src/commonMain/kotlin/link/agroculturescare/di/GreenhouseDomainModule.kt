package link.agroculturescare.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.error.BlockingExceptionsResolver
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.remote.MockedGreenhouseSource
import link.agroculturescare.data.remote.SiteNetworkSourceImpl
import link.agroculturescare.greenhouse.model.SiteApiConfig
import org.koin.core.qualifier.named
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.data.repository.GreenhouseHistoryRepository
import link.agroculturescare.data.repository.GreenhouseSnapshotRepository
import link.agroculturescare.domain.GreenhouseSnapshotCacheKeyProvider
import link.agroculturescare.domain.GreenhouseClockProvider
import link.agroculturescare.domain.SiteAccessCredentialProvider
import link.agroculturescare.domain.CurrentWeatherLocationProvider
import link.agroculturescare.domain.usecase.ResolveWeatherLocationUseCase
import link.agroculturescare.domain.GreenhouseUseCasesImpl
import link.agroculturescare.domain.usecase.LoadGreenhouseUseCase
import link.agroculturescare.domain.usecase.LoadWeatherUseCase
import link.agroculturescare.greenhouse.model.GreenhouseUseCases
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.bind
import org.koin.dsl.module
import kotlin.time.Clock

val greenhouseDomainModule = module {
    single<GreenhouseClockProvider> { GreenhouseClockProvider { Clock.System.now() } }
    single { CurrentWeatherLocationProvider() }
    factory { ResolveWeatherLocationUseCase(get(), get(), Dispatchers.Default, DefaultExceptionsResolver()) }
    factory<GreenhouseSource> {
        val config = getOrNull<SiteApiConfig>()
        if (config?.isConfigured == true) SiteNetworkSourceImpl(get(named<SiteNetworkSourceImpl>()), config, get(), getOrNull<SiteAccessCredentialProvider>())
        else MockedGreenhouseSource(get())
    }
    factoryOf(::GreenhouseRepository)
    factoryOf(::GreenhouseHistoryRepository)
    factoryOf(::GreenhouseSnapshotRepository)
    factory<GreenhouseSnapshotCacheKeyProvider> {
        val config = getOrNull<SiteApiConfig>()
        GreenhouseSnapshotCacheKeyProvider {
            config?.takeIf { it.isConfigured }?.let { "SIMULATOR:${it.baseUrl.trimEnd('/')}:${it.zoneId}" }
        }
    }
    factory { LoadGreenhouseUseCase(get(), get(), Dispatchers.Default, BlockingExceptionsResolver(),
        getOrNull<LoadWeatherUseCase>(), getOrNull<GreenhouseHistoryRepository>(),
        getOrNull<GreenhouseSnapshotRepository>(), get()) }
    factoryOf(::GreenhouseUseCasesImpl) bind GreenhouseUseCases::class
}
