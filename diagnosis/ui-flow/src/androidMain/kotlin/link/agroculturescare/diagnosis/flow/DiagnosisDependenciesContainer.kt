package link.agroculturescare.diagnosis.flow

import link.agroculturescare.diagnosis.model.DiagnosisUseCases

class DiagnosisDependenciesContainer(
    val useCases: DiagnosisUseCases,
    val externalNavigator: DiagnosisExternalNavigator,
)
