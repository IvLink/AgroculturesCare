package link.agroculturescare

import android.app.Application
import link.agroculturescare.agent.di.agentModule
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.diagnosis.di.diagnosisModule
import link.agroculturescare.di.configModule
import link.agroculturescare.di.scanModule
import link.agroculturescare.di.uiModule
import link.agroculturescare.dose.di.doseModule
import link.agroculturescare.rag.di.ragModule
import link.agroculturescare.web.di.webSearchModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.module.Module

// Keep the alphabetical order
val appComponent: List<Module> =
    listOf(
        agentModule,
        configModule,
        coreModule,
        diagnosisModule,
        doseModule,
        ragModule,
        scanModule,
        uiModule,
        webSearchModule
    )

class AgroApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@AgroApplication)
            modules(appComponent)
        }
    }
}
