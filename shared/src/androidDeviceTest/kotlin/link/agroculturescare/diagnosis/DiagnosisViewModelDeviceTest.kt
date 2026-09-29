package link.agroculturescare.diagnosis

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import link.agroculturescare.DiagnosisUIEvent
import link.agroculturescare.DiagnosisViewModel
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult
import org.junit.Test
import org.junit.runner.RunWith

/** Эмулятор: все шаги через один агрегат, без Gemma, сети и файлов моделей. */
@RunWith(AndroidJUnit4::class)
class DiagnosisViewModelDeviceTest {
    @Test
    fun diagnosisProductsAndDoseKeepTheirInputsAndResolveOffMain() = runBlocking {
        val disease = "Фитофтороз (фитофторозная гниль) пасленовых"
        val questions = mutableListOf<AskKnowledgeParams>()
        val productQueries = mutableListOf<SearchWebParams>()
        val calculations = mutableListOf<CalculateDoseParams>()
        val useCases = object : DiagnosisUseCases {
            override val prepare: UseCase<Unit, Boolean>
                get() {
                    checkOffMain()
                    return object : UseCase<Unit, Boolean> {
                        override suspend fun execute(param: Unit): Result<Boolean> = Result.success(true)
                    }
                }
            override val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer>
                get() {
                    checkOffMain()
                    return object : UseCase<AskKnowledgeParams, KnowledgeAnswer> {
                        override suspend fun execute(param: AskKnowledgeParams): Result<KnowledgeAnswer> {
                            questions += param
                            return Result.success(KnowledgeAnswer(
                                text = "Меры борьбы с фитофторозом",
                                documents = listOf(RetrievedDocument(
                                    text = "$disease\n\nВозбудитель болезни:\nPhytophthora infestans",
                                    relevance = 1f,
                                    section = "Возбудитель болезни",
                                    title = disease
                                ))
                            ))
                        }
                    }
                }
            override val search: UseCase<SearchWebParams, List<WebSearchResult>>
                get() {
                    checkOffMain()
                    return object : UseCase<SearchWebParams, List<WebSearchResult>> {
                        override suspend fun execute(param: SearchWebParams): Result<List<WebSearchResult>> {
                            productQueries += param
                            return Result.success(listOf(WebSearchResult("Препарат А", "https://example.org/a", "Цена")))
                        }
                    }
                }
            override val calculate: UseCase<CalculateDoseParams, DoseCalculation>
                get() {
                    checkOffMain()
                    return object : UseCase<CalculateDoseParams, DoseCalculation> {
                        override suspend fun execute(param: CalculateDoseParams): Result<DoseCalculation> {
                            calculations += param
                            return Result.success(DoseCalculation(0.01, 0.05, "l"))
                        }
                    }
                }
        }
        val viewModel = DiagnosisViewModel(SavedStateHandle(), useCases)
        withTimeout(5_000) { viewModel.state.first { it.busy == null } }

        viewModel.onUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
        val answer = withTimeout(5_000) {
            viewModel.state.first { it.diagnosis != null && it.busy == null }
        }
        assertEquals(disease, answer.disease)
        assertEquals("Меры борьбы с фитофторозом", answer.diagnosis)
        assertEquals(listOf(AskKnowledgeParams("$disease: симптомы, возбудитель, условия развития и меры борьбы")), questions)

        viewModel.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        val offers = withTimeout(5_000) { viewModel.state.first { it.offers.isNotEmpty() && it.busy == null } }
        assertEquals("Препарат А", offers.offers.single().title)
        assertEquals(listOf(SearchWebParams(query = "фунгицид $disease купить")), productQueries)

        viewModel.onUIEvent(DiagnosisUIEvent.OnShowDoseForm)
        viewModel.onUIEvent(DiagnosisUIEvent.OnCalculate("100", "m2", "5", "l"))
        val calculation = withTimeout(5_000) { viewModel.state.first { it.calculation != null && it.busy == null } }
        assertNotNull(calculation.calculation)
        assertEquals(listOf(CalculateDoseParams(100.0, "m2", 5.0, "l")), calculations)
    }
}

private fun checkOffMain() {
    check(Looper.myLooper() != Looper.getMainLooper()) { "UseCase разрешён на Main" }
}
