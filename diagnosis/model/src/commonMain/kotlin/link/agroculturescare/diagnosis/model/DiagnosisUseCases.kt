package link.agroculturescare.diagnosis.model

import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult

/** Упорядоченные шаги диагноза; тяжёлые реализации разрешаются только при обращении к свойству. */
interface DiagnosisUseCases {
    val prepare: UseCase<Unit, Boolean>
    val buildDiagnosisQuery: UseCase<String, String>
    val buildProductQuery: UseCase<BuildProductSearchParams, String?>
    val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer>
    val search: UseCase<SearchWebParams, List<WebSearchResult>>
    val calculate: UseCase<CalculateDoseParams, DoseCalculation>
}
