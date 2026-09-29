package link.agroculturescare.diagnosis.domain

import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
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

/** Единственная точка Koin-разрешения четырёх шагов flow; создание агрегата не загружает модели. */
class DiagnosisUseCasesImpl : DiagnosisUseCases, KoinComponent {
    override val prepare: UseCase<Unit, Boolean> by inject<PrepareKnowledgeUseCase>()
    override val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer> by inject<AskKnowledgeUseCase>()
    override val search: UseCase<SearchWebParams, List<WebSearchResult>> by inject<SearchWebUseCase>()
    override val calculate: UseCase<CalculateDoseParams, DoseCalculation> by inject<CalculateDoseUseCase>()
}
