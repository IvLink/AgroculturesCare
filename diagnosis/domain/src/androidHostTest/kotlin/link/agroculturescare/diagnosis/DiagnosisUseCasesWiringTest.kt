package link.agroculturescare.diagnosis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.diagnosis.di.diagnosisModule
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.dose.di.doseModule
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.rag.domain.usecase.AskKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

internal class DiagnosisUseCasesWiringTest {
    @Test
    fun whenFlowAggregateIsCreatedThenHeavyModelsStayLazyAndDoseStillWorks() = runBlocking {
        val heavy = mutableListOf<String>()
        val application = startKoin {
            modules(
                coreModule,
                doseModule,
                diagnosisModule,
                module {
                    factory<PrepareKnowledgeUseCase> {
                        heavy += "prepare"
                        error("Не открывать E5 при создании ViewModel")
                    }
                    factory<AskKnowledgeUseCase> {
                        heavy += "ask"
                        error("Не открывать Gemma при создании ViewModel")
                    }
                    factory<SearchWebUseCase> {
                        heavy += "search"
                        error("Не запускать HTTP-клиент до запроса товаров")
                    }
                }
            )
        }
        try {
            val useCases = application.koin.get<DiagnosisUseCases>()
            assertEquals(emptyList(), heavy, "Разрешение агрегата должно быть дешёвым")
            assertEquals(
                "фитофтороз: симптомы, возбудитель, условия развития и меры борьбы",
                useCases.buildDiagnosisQuery.execute("фитофтороз").getOrThrow()
            )
            assertNull(useCases.buildProductQuery.execute(BuildProductSearchParams(
                "Мозаика томата",
                listOf(RetrievedDocument(text = "Возбудитель — вирус", relevance = 1f, section = "Возбудитель болезни"))
            )).getOrThrow())
            assertEquals(emptyList(), heavy, "Построение запросов не должно создавать модели или HTTP")

            val result = useCases.calculate.execute(
                CalculateDoseParams(areaValue = 100.0, areaUnit = "m2", doseRatePerHa = 5.0, doseUnit = "l")
            ).getOrThrow()

            assertEquals(0.01, result.areaHa, 1e-9)
            assertEquals(0.05, result.productNeeded, 1e-9)
            assertEquals("l", result.productUnit)
            assertEquals(emptyList(), heavy, "Расчёт не должен загружать E5/Gemma или web")
        } finally {
            stopKoin()
        }
    }
}
