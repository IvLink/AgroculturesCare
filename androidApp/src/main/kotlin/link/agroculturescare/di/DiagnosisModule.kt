package link.agroculturescare.di

import link.agroculturescare.diagnosis.di.diagnosisModule as diagnosisDomainModule
import link.agroculturescare.diagnosis.flow.di.diagnosisUiFlowModule
import org.koin.dsl.module

val diagnosisModule = module {
    includes(diagnosisDomainModule, diagnosisUiFlowModule)
}
