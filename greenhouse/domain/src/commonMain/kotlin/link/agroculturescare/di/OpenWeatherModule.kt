package link.agroculturescare.di

import kotlinx.coroutines.Dispatchers
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.remote.OpenWeatherNetworkSource
import link.agroculturescare.data.remote.OpenWeatherNetworkSourceImpl
import link.agroculturescare.data.repository.WeatherRepository
import link.agroculturescare.domain.usecase.LoadWeatherUseCase
import org.koin.core.module.dsl.factoryOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

val openWeatherModule = module {
    factory<OpenWeatherNetworkSource> { OpenWeatherNetworkSourceImpl(get(named<OpenWeatherNetworkSourceImpl>()), get()) }
    factoryOf(::WeatherRepository)
    single { LoadWeatherUseCase(get(), get(), get(), Dispatchers.Default, DefaultExceptionsResolver()) }
}
