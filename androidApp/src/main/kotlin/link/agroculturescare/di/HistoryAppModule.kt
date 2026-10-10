package link.agroculturescare.di

import link.agroculturescare.history.flow.di.historyUiFlowModule
import org.koin.dsl.module

val historyAppModule = module { includes(historyDomainModule, historyAndroidDataModule, historyUiFlowModule) }
