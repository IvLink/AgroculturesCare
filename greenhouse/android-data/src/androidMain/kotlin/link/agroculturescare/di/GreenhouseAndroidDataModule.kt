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
import link.agroculturescare.greenhouse.model.SiteApiConfig
import link.agroculturescare.greenhouse.model.MeasurementOrigin

val greenhouseAndroidDataModule = module {
    single<DeviceLocationProvider> { AndroidDeviceLocationProvider(androidContext()) }
    factory { GreenhouseDatabaseProvider(androidContext(), get()) }
    single {
        val config = getOrNull<SiteApiConfig>()?.takeIf { it.isConfigured }
        val name = when (config?.source) {
            MeasurementOrigin.FIXTURE -> "greenhouse-fixture-${config.boardId}.db"
            MeasurementOrigin.DEVICE -> "greenhouse-device-${config.boardId}.db"
            else -> "greenhouse-measurements.db"
        }
        get<GreenhouseDatabaseProvider>().create(name)
    }
    single<GreenhouseHistorySource> { SqliteGreenhouseHistorySource(get()) }
    single<GreenhouseSnapshotSource> { SqliteGreenhouseSnapshotSource(get()) }
}
