package link.agroculturescare.diagnosis

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import link.agroculturescare.DiagnosisSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import link.agroculturescare.DiagnosisUIEvent
import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.diagnosis.flow.di.diagnosisUiFlowModule
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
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
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Эмулятор: все шаги через один агрегат, без Gemma, сети и файлов моделей. */
@RunWith(AndroidJUnit4::class)
class DiagnosisViewModelDeviceTest {
    @Test
    fun diagnosisProductsAndDoseKeepTheirInputsAndResolveOffMain() = runBlocking {
        val disease = "Фитофтороз (фитофторозная гниль) пасленовых"
        val questions = mutableListOf<AskKnowledgeParams>()
        val productQueries = mutableListOf<SearchWebParams>()
        val calculations = mutableListOf<CalculateDoseParams>()
        val diagnosisInputs = mutableListOf<String>()
        val productInputs = mutableListOf<BuildProductSearchParams>()
        val documents = listOf(RetrievedDocument(
            text = "$disease\n\nВозбудитель болезни:\nPhytophthora infestans",
            relevance = 1f,
            section = "Возбудитель болезни",
            title = disease
        ))
        val useCases = object : DiagnosisUseCases {
            override val buildDiagnosisQuery: UseCase<String, String>
                get() {
                    checkOffMain()
                    return object : UseCase<String, String> {
                        override suspend fun execute(param: String): Result<String> {
                            diagnosisInputs += param
                            return Result.success("Запрос из domain: $param")
                        }
                    }
                }
            override val buildProductQuery: UseCase<BuildProductSearchParams, String?>
                get() {
                    checkOffMain()
                    return object : UseCase<BuildProductSearchParams, String?> {
                        override suspend fun execute(param: BuildProductSearchParams): Result<String?> {
                            productInputs += param
                            return Result.success("Товарный запрос из domain")
                        }
                    }
                }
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
                                documents = documents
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
        val application = koinApplication {
            modules(diagnosisUiFlowModule, module { single<DiagnosisUseCases> { useCases } })
        }
        val viewModel = application.koin.get<DiagnosisViewModel> { parametersOf(SavedStateHandle()) }
        withTimeout(5_000) { viewModel.state.first { it.busy == null } }

        viewModel.onUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
        val answer = withTimeout(5_000) {
            viewModel.state.first { it.diagnosis != null && it.busy == null }
        }
        assertEquals(disease, answer.disease)
        assertEquals("Меры борьбы с фитофторозом", answer.diagnosis)
        assertEquals(listOf(disease), diagnosisInputs)
        assertEquals(listOf(AskKnowledgeParams("Запрос из domain: $disease")), questions)

        viewModel.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        val offers = withTimeout(5_000) { viewModel.state.first { it.offers.isNotEmpty() && it.busy == null } }
        assertEquals("Препарат А", offers.offers.single().title)
        assertEquals(listOf(BuildProductSearchParams(disease, documents)), productInputs)
        assertEquals(listOf(SearchWebParams(query = "Товарный запрос из domain")), productQueries)

        viewModel.onUIEvent(DiagnosisUIEvent.OnShowDoseForm)
        viewModel.onUIEvent(DiagnosisUIEvent.OnCalculate("100", "m2", "5", "l"))
        val calculation = withTimeout(5_000) { viewModel.state.first { it.calculation != null && it.busy == null } }
        assertNotNull(calculation.calculation)
        assertEquals(listOf(CalculateDoseParams(100.0, "m2", 5.0, "l")), calculations)
        application.close()
    }

    @Test
    fun restoresDocumentsAndSkipsWebWhenDomainFindsNoProductQuery() = runBlocking {
        val documents = listOf(RetrievedDocument(
            text = "Возбудитель — вирус",
            relevance = 1f,
            section = "Возбудитель болезни",
            title = "Мозаика томата"
        ))
        val snapshot = DiagnosisSnapshot("Мозаика томата", "Сохранённый ответ", documents)
        val inputs = mutableListOf<BuildProductSearchParams>()
        val useCases = object : DiagnosisUseCases {
            override val prepare: UseCase<Unit, Boolean> get() = error("Восстановление не должно загружать E5")
            override val buildDiagnosisQuery: UseCase<String, String> get() = error("Диагноз уже сохранён")
            override val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer> get() = error("Не загружать Gemma")
            override val search: UseCase<SearchWebParams, List<WebSearchResult>> get() = error("Не искать средство против вируса")
            override val calculate: UseCase<CalculateDoseParams, DoseCalculation> get() = error("Расчёт не запрошен")
            override val buildProductQuery: UseCase<BuildProductSearchParams, String?>
                get() {
                    checkOffMain()
                    return object : UseCase<BuildProductSearchParams, String?> {
                        override suspend fun execute(param: BuildProductSearchParams): Result<String?> {
                            inputs += param
                            return Result.success(null)
                        }
                    }
                }
        }
        val saved = SavedStateHandle(mapOf("diagnosis" to Json.encodeToString(snapshot)))
        val application = koinApplication {
            modules(diagnosisUiFlowModule, module { single<DiagnosisUseCases> { useCases } })
        }
        try {
            val viewModel = application.koin.get<DiagnosisViewModel> { parametersOf(saved) }
            assertEquals("Сохранённый ответ", viewModel.state.value.diagnosis)
            assertNull(viewModel.state.value.busy)
            viewModel.onUIEvent(DiagnosisUIEvent.OnFindProducts)
            val state = withTimeout(5_000) { viewModel.state.first { it.noProducts != null && it.busy == null } }
            assertEquals(listOf(BuildProductSearchParams("Мозаика томата", documents)), inputs)
            assertTrue(state.noProducts.orEmpty().contains("Препаратов против самого вируса не существует"))
            assertTrue(state.offers.isEmpty())
            assertNull(state.error)
        } finally {
            application.close()
        }
    }
}

private fun checkOffMain() {
    check(Looper.myLooper() != Looper.getMainLooper()) { "UseCase разрешён на Main" }
}
