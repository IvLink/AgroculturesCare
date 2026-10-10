package link.agroculturescare.di

import java.io.File
import link.agroculturescare.data.local.HistoryLocalSource
import link.agroculturescare.data.local.ObservationsDatabase
import link.agroculturescare.data.local.SqliteHistoryLocalSource
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import org.koin.dsl.onClose

val historyAndroidDataModule = module {
    single { ObservationsDatabase(androidContext()) } onClose { it?.close() }
    single<HistoryLocalSource> { SqliteHistoryLocalSource(get(), File(androidContext().filesDir, "phone-observations")) }
}
