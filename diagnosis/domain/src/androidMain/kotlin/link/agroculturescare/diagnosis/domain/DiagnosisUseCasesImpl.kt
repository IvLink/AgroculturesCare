package link.agroculturescare.diagnosis.domain

import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
import link.agroculturescare.diagnosis.domain.usecase.BuildDiagnosisQueryUseCase
import link.agroculturescare.diagnosis.domain.usecase.BuildProductSearchQueryUseCase
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.rag.domain.usecase.AskKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Ленивое Koin-разрешение шагов и построителей запросов; создание агрегата не загружает модели. */
class DiagnosisUseCasesImpl : DiagnosisUseCases, KoinComponent {
    override val prepare: UseCase<Unit, Boolean> by inject<PrepareKnowledgeUseCase>()
    override val buildDiagnosisQuery: UseCase<String, String> by inject<BuildDiagnosisQueryUseCase>()
    override val buildProductQuery: UseCase<BuildProductSearchParams, String?> by inject<BuildProductSearchQueryUseCase>()
    override val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer> by inject<AskKnowledgeUseCase>()
    override val search: UseCase<SearchWebParams, List<WebSearchResult>> by inject<SearchWebUseCase>()
    override val calculate: UseCase<CalculateDoseParams, DoseCalculation> by inject<CalculateDoseUseCase>()
}
