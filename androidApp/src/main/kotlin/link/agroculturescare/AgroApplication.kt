package link.agroculturescare

import android.app.Application
import link.agroculturescare.di.agentAppModule
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.di.diagnosisAppModule
import link.agroculturescare.di.configModule
import link.agroculturescare.di.scanModule
import link.agroculturescare.di.doseModule
import link.agroculturescare.di.greenhouseAppModule
import link.agroculturescare.di.historyAppModule
import link.agroculturescare.di.permissionsAppModule
import link.agroculturescare.di.ragModule
import link.agroculturescare.di.webSearchModule
import link.agroculturescare.downloader.di.modelDownloadModule
import link.agroculturescare.runtime.AgroApplicationRuntime
import org.koin.core.module.Module

// Keep the alphabetical order
val appComponent: List<Module> =
    listOf(
        agentAppModule,
        configModule,
        coreModule,
        diagnosisAppModule,
        doseModule,
        greenhouseAppModule,
        historyAppModule,
        modelDownloadModule,
        permissionsAppModule,
        ragModule,
        scanModule,
        webSearchModule
    )

class AgroApplication : Application() {
    lateinit var runtime: AgroApplicationRuntime
        private set
    override fun onCreate() {
        super.onCreate()
        runtime = AgroApplicationRuntime(this, appComponent)
        if (BuildConfig.FIREBASE_CONFIGURED) link.agroculturescare.push.AndroidPushSyncScheduler(this).schedule()
    }
}
