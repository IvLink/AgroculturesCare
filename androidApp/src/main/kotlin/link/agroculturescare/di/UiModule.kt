package link.agroculturescare.di

import link.agroculturescare.AgentViewModel
import link.agroculturescare.DiagnosisViewModel
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.agent.domain.usecase.AskAgentUseCase
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.rag.domain.usecase.AskKnowledgeUseCase
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.scan.flow.ScanViewModel
import link.agroculturescare.web.domain.usecase.SearchWebUseCase
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Единственное место, где UI встречается с графом. Живёт в androidApp, а не в shared, потому что
 * ViewModel к экрану привязывает Android (koin-android), а shared про Android-жизненный цикл не знает.
 *
 * Use case'ы передаются провайдерами, а не значениями: за ними стоят GemmaEngine (2.6 ГБ) и
 * эмбеддер (118 МБ), а ViewModel создаётся на главном потоке. См. AgentViewModel.
 */
val uiModule = module {
    /*
     * `it.get()` — это SavedStateHandle: koin-android подставляет его через ParametersHolder
     * (AndroidParametersHolder), а не из графа. Зачем он — см. DiagnosisSnapshot: наш процесс с
     * загруженной Gemma убивает lowmemorykiller, стоит открыть ссылку магазина в браузере.
     */
    viewModel {
        DiagnosisViewModel(
            saved = it.get(),
            prepareKnowledge = { get<PrepareKnowledgeUseCase>() },
            askKnowledge = { get<AskKnowledgeUseCase>() },
            searchWeb = { get<SearchWebUseCase>() },
            calculateDose = { get<CalculateDoseUseCase>() }
        )
    }
    viewModel {
        AgentViewModel(
            prepareKnowledge = { get<PrepareKnowledgeUseCase>() },
            askAgent = { get<AskAgentUseCase>() },
            progress = get<AgentProgressReader>()
        )
    }
    viewModel { ScanViewModel() }
}
