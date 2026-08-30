package link.agroculturescare

import android.app.Application
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.rag.di.ragModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.module.Module

// Keep the alphabetical order
val appComponent: List<Module> = listOf(coreModule, ragModule)

class AgroApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@AgroApplication)
            modules(appComponent)
        }
    }
}
