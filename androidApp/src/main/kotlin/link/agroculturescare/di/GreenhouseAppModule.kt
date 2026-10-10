package link.agroculturescare.di

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import link.agroculturescare.BuildConfig
import link.agroculturescare.data.remote.OpenWeatherConfig
import link.agroculturescare.data.remote.OpenWeatherConfigProvider
import link.agroculturescare.data.remote.OpenWeatherNetworkSourceImpl
import link.agroculturescare.greenhouse.flow.di.greenhouseUiFlowModule
import link.agroculturescare.domain.CurrentWeatherLocationProvider
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose

val greenhouseAppModule = module {
    includes(greenhouseDomainModule, greenhouseUiFlowModule, openWeatherModule, greenhouseAndroidDataModule)
    single<OpenWeatherConfigProvider> {
        val locations = get<CurrentWeatherLocationProvider>()
        OpenWeatherConfigProvider { OpenWeatherConfig(BuildConfig.OPENWEATHER_API_KEY, locations.current) }
    }
    single(named<OpenWeatherNetworkSourceImpl>()) {
        HttpClient(CIO) {
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 20_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
        }
    } onClose { it?.close() }
}
