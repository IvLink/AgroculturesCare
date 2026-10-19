package link.agroculturescare.di

import link.agroculturescare.BuildConfig
import link.agroculturescare.data.WeatherClientProvider
import link.agroculturescare.data.SiteClientProvider
import link.agroculturescare.data.remote.SiteNetworkSourceImpl
import link.agroculturescare.greenhouse.model.SiteApiConfig
import link.agroculturescare.data.remote.OpenWeatherConfig
import link.agroculturescare.data.remote.OpenWeatherConfigProvider
import link.agroculturescare.data.remote.OpenWeatherNetworkSourceImpl
import link.agroculturescare.greenhouse.flow.di.greenhouseUiFlowModule
import link.agroculturescare.domain.CurrentWeatherLocationProvider
import link.agroculturescare.data.local.PushLocalSource
import link.agroculturescare.data.remote.PushNetworkSource
import link.agroculturescare.data.remote.PushNetworkSourceImpl
import link.agroculturescare.domain.*
import link.agroculturescare.push.*
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.android.ext.koin.androidContext
import link.agroculturescare.data.local.SiteAccessLocalSource
import link.agroculturescare.data.remote.SiteAccessNetworkSource
import link.agroculturescare.data.remote.SiteAccessNetworkSourceImpl
import link.agroculturescare.security.AndroidSiteAccessLocalSource

val greenhouseAppModule = module {
    includes(greenhouseDomainModule, greenhouseUiFlowModule, openWeatherModule, greenhouseAndroidDataModule)
    includes(greenhousePushDomainModule)
    includes(greenhouseAccessDomainModule)
    single { SiteApiConfig(BuildConfig.GREENHOUSE_API_BASE_URL, BuildConfig.GREENHOUSE_ZONE_ID,
        link.agroculturescare.greenhouse.model.MeasurementOrigin.valueOf(BuildConfig.GREENHOUSE_SOURCE.uppercase()), BuildConfig.GREENHOUSE_BOARD_ID) }
    factory { SiteClientProvider(get()) }
    single(named<SiteNetworkSourceImpl>()) { get<SiteClientProvider>().create() }
    single { AndroidPushLocalSource(androidContext(), get()) }
    single<PushLocalSource> { get<AndroidPushLocalSource>() }
    single<SiteAccessLocalSource> { AndroidSiteAccessLocalSource(androidContext(), get(), get<PushLocalSource>()) }
    factory<SiteAccessNetworkSource> { SiteAccessNetworkSourceImpl(get(named<SiteNetworkSourceImpl>()), get()) }
    factory<SiteAccessEvents> {
        val scheduler = get<PushSyncScheduler>()
        SiteAccessEvents { scheduler.schedule() }
    }
    single { AndroidPushAvailabilityProvider(androidContext(), get()) }
    single<PushAvailabilityProvider> { get<AndroidPushAvailabilityProvider>() }
    single<PushRegistrationIdProvider> { FirebaseRegistrationIdProvider(androidContext()) }
    single<PushSyncScheduler> { AndroidPushSyncScheduler(androidContext()) }
    factory<PushNetworkSource> { PushNetworkSourceImpl(get(named<SiteNetworkSourceImpl>()), get(), get<SiteAccessCredentialProvider>()) }
    single { SiteNotificationPoster(androidContext(), get(), get()) }
    single<OpenWeatherConfigProvider> {
        val locations = get<CurrentWeatherLocationProvider>()
        OpenWeatherConfigProvider { OpenWeatherConfig(BuildConfig.OPENWEATHER_API_KEY, locations.current) }
    }
    factory { WeatherClientProvider(get()) }
    single(named<OpenWeatherNetworkSourceImpl>()) { get<WeatherClientProvider>().create() }
}
