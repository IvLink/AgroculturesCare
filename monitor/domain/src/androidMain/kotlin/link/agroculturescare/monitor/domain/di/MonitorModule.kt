package link.agroculturescare.monitor.domain.di

import link.agroculturescare.monitor.domain.MockMonitorApi
import link.agroculturescare.monitor.domain.MonitorApi
import org.koin.dsl.module

val monitorDomainModule = module {
    // Switch to HttpMonitorApi when Pi is available
    single<MonitorApi> { MockMonitorApi() }
}
