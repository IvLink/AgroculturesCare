package link.agroculturescare.diagnosis.flow.di

import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val diagnosisUiFlowModule = module {
    viewModel {
        DiagnosisViewModel(saved = it.get(), useCases = get<DiagnosisUseCases>())
    }
}
