package link.agroculturescare.di

import link.agroculturescare.di.diagnosisModule as diagnosisDomainModule
import link.agroculturescare.diagnosis.flow.di.diagnosisUiFlowModule
import org.koin.dsl.module

val diagnosisAppModule = module {
    includes(diagnosisDomainModule, diagnosisUiFlowModule)
}
