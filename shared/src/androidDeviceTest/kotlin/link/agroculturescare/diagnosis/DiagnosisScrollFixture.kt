package link.agroculturescare.diagnosis

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import link.agroculturescare.DiagnosisSnapshot
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult

internal class DiagnosisScrollFixture {
    val disease = "Фитофтороз тестового томата"
    val diagnosis = buildString {
        append("## Меры борьбы\n\n")
        repeat(28) { index ->
            append("Рекомендация ${index + 1}: осмотрите листья, удалите повреждённые части и проверьте условия выращивания. ")
            append("Сохранённый ответ должен оставаться доступным независимо от результата интернет-поиска.\n\n")
        }
        append("Конец сохранённых рекомендаций.")
    }
    val documents = listOf(RetrievedDocument(text = "reference product metadata", relevance = 0.91f,
        section = "Меры борьбы", title = disease))
    val snapshot = DiagnosisSnapshot(disease, diagnosis, documents)
    val productInputs = CopyOnWriteArrayList<BuildProductSearchParams>()
    val searchInputs = CopyOnWriteArrayList<SearchWebParams>()
    val requests = CopyOnWriteArrayList<PendingProductSearch>()
    val forbiddenCalls = CopyOnWriteArrayList<String>()
    val model = AtomicReference<DiagnosisViewModel>()
    val query = "test product query from retained reference"
    val useCases = object : DiagnosisUseCases {
        override val prepare: UseCase<Unit, Boolean> get() = forbidden("prepare")
        override val buildDiagnosisQuery: UseCase<String, String> get() = forbidden("diagnosis query")
        override val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer> get() = forbidden("Gemma answer")
        override val calculate: UseCase<CalculateDoseParams, DoseCalculation> get() = forbidden("calculation")
        override val buildProductQuery: UseCase<BuildProductSearchParams, String?>
            get() = object : UseCase<BuildProductSearchParams, String?> {
                override suspend fun execute(param: BuildProductSearchParams): Result<String?> {
                    productInputs += param
                    return Result.success(query)
                }
            }
        override val search: UseCase<SearchWebParams, List<WebSearchResult>>
            get() = object : UseCase<SearchWebParams, List<WebSearchResult>> {
                override suspend fun execute(param: SearchWebParams): Result<List<WebSearchResult>> {
                    searchInputs += param
                    val pending = PendingProductSearch(param)
                    requests += pending
                    return pending.reply.await()
                }
            }
    }

    private fun forbidden(name: String): Nothing {
        forbiddenCalls += name
        error("Restored optional step must not resolve $name")
    }

    fun releaseReplies() { requests.forEach { it.reply.cancel() } }
}
