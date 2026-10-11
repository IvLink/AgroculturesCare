package link.agroculturescare.di

import link.agroculturescare.BuildConfig
import link.agroculturescare.data.WeatherClientProvider
import link.agroculturescare.data.remote.OpenWeatherConfig
import link.agroculturescare.data.remote.OpenWeatherConfigProvider
import link.agroculturescare.data.remote.OpenWeatherNetworkSourceImpl
import link.agroculturescare.greenhouse.flow.di.greenhouseUiFlowModule
import link.agroculturescare.domain.CurrentWeatherLocationProvider
import org.koin.core.qualifier.named
import org.koin.dsl.module

val greenhouseAppModule = module {
    includes(greenhouseDomainModule, greenhouseUiFlowModule, openWeatherModule, greenhouseAndroidDataModule)
    single<OpenWeatherConfigProvider> {
        val locations = get<CurrentWeatherLocationProvider>()
        OpenWeatherConfigProvider { OpenWeatherConfig(BuildConfig.OPENWEATHER_API_KEY, locations.current) }
    }
    factory { WeatherClientProvider(get()) }
    single(named<OpenWeatherNetworkSourceImpl>()) { get<WeatherClientProvider>().create() }
}
