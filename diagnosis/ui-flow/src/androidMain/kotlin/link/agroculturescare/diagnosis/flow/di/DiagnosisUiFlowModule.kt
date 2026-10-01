package link.agroculturescare.diagnosis.flow.di

import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.diagnosis.flow.DiagnosisDependenciesContainer
import link.agroculturescare.diagnosis.flow.DiagnosisExternalNavigator
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val diagnosisUiFlowModule = module {
    factory { (navigator: DiagnosisExternalNavigator) -> DiagnosisDependenciesContainer(get(), navigator) }
    viewModel {
        DiagnosisViewModel(saved = it.get(), useCases = get<DiagnosisUseCases>())
    }
}
