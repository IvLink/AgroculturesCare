package link.agroculturescare.di

import java.io.File
import link.agroculturescare.data.local.HistoryLocalSource
import link.agroculturescare.data.local.ObservationsDatabase
import link.agroculturescare.data.local.ObservationsDatabaseProvider
import link.agroculturescare.data.local.SqliteHistoryLocalSource
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val historyAndroidDataModule = module {
    factory { ObservationsDatabaseProvider(androidContext(), get()) }
    single { get<ObservationsDatabaseProvider>().create() }
    single<HistoryLocalSource> { SqliteHistoryLocalSource(get(), File(androidContext().filesDir, "phone-observations")) }
}
