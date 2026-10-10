package link.agroculturescare.di

import link.agroculturescare.data.location.AndroidDeviceLocationProvider
import link.agroculturescare.domain.DeviceLocationProvider
import link.agroculturescare.data.local.GreenhouseHistorySource
import link.agroculturescare.data.local.GreenhouseMeasurementsDatabase
import link.agroculturescare.data.local.SqliteGreenhouseHistorySource
import org.koin.dsl.onClose
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val greenhouseAndroidDataModule = module {
    single<DeviceLocationProvider> { AndroidDeviceLocationProvider(androidContext()) }
    single { GreenhouseMeasurementsDatabase(androidContext()) } onClose { it?.close() }
    single<GreenhouseHistorySource> { SqliteGreenhouseHistorySource(get()) }
}
