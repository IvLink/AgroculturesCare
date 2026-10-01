package link.agroculturescare.diagnosis.di

import link.agroculturescare.diagnosis.domain.DiagnosisUseCasesImpl
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import kotlinx.coroutines.Dispatchers
import link.agroculturescare.diagnosis.domain.usecase.BuildDiagnosisQueryUseCase
import link.agroculturescare.diagnosis.domain.usecase.BuildProductSearchQueryUseCase
import org.koin.core.module.dsl.factoryOf
import org.koin.dsl.bind
import org.koin.dsl.module

val diagnosisModule = module {
    factoryOf(::DiagnosisUseCasesImpl) bind DiagnosisUseCases::class
    factory { BuildDiagnosisQueryUseCase(Dispatchers.Default, get()) }
    factory { BuildProductSearchQueryUseCase(Dispatchers.Default, get()) }
}
