package link.agroculturescare.di

import link.agroculturescare.data.location.AndroidDeviceLocationProvider
import link.agroculturescare.domain.DeviceLocationProvider
import link.agroculturescare.data.local.GreenhouseHistorySource
import link.agroculturescare.data.local.GreenhouseMeasurementsDatabase
import link.agroculturescare.data.local.GreenhouseDatabaseProvider
import link.agroculturescare.data.local.SqliteGreenhouseHistorySource
import link.agroculturescare.data.local.GreenhouseSnapshotSource
import link.agroculturescare.data.local.SqliteGreenhouseSnapshotSource
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val greenhouseAndroidDataModule = module {
    single<DeviceLocationProvider> { AndroidDeviceLocationProvider(androidContext()) }
    factory { GreenhouseDatabaseProvider(androidContext(), get()) }
    single { get<GreenhouseDatabaseProvider>().create() }
    single<GreenhouseHistorySource> { SqliteGreenhouseHistorySource(get()) }
    single<GreenhouseSnapshotSource> { SqliteGreenhouseSnapshotSource(get()) }
}
