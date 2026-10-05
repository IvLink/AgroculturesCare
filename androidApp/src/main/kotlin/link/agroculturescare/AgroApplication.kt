package link.agroculturescare

import android.app.Application
import link.agroculturescare.di.agentAppModule
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.di.diagnosisAppModule
import link.agroculturescare.di.configModule
import link.agroculturescare.di.scanModule
import link.agroculturescare.di.doseModule
import link.agroculturescare.di.ragModule
import link.agroculturescare.di.webSearchModule
import link.agroculturescare.monitor.domain.di.monitorDomainModule
import link.agroculturescare.monitor.ui.di.monitorUiFlowModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module

// Keep the alphabetical order
val appComponent: List<Module> =
    listOf(
        agentAppModule,
        configModule,
        coreModule,
        diagnosisAppModule,
        doseModule,
        module { includes(monitorDomainModule, monitorUiFlowModule) },
        ragModule,
        scanModule,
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
