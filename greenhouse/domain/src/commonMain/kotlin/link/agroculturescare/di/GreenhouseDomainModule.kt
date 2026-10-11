package link.agroculturescare.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.core.error.BlockingExceptionsResolver
import link.agroculturescare.data.remote.GreenhouseSource
import link.agroculturescare.data.remote.MockedGreenhouseSource
import link.agroculturescare.data.repository.GreenhouseRepository
import link.agroculturescare.data.repository.GreenhouseHistoryRepository
import link.agroculturescare.domain.GreenhouseClockProvider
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
    factory<GreenhouseSource> { MockedGreenhouseSource(get()) }
    factoryOf(::GreenhouseRepository)
    factoryOf(::GreenhouseHistoryRepository)
    factory { LoadGreenhouseUseCase(get(), get(), Dispatchers.Default, BlockingExceptionsResolver(),
        getOrNull<LoadWeatherUseCase>(), getOrNull<GreenhouseHistoryRepository>()) }
    factoryOf(::GreenhouseUseCasesImpl) bind GreenhouseUseCases::class
}
