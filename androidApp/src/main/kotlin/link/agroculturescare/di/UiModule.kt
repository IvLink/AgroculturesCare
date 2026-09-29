package link.agroculturescare.di

import link.agroculturescare.AgentViewModel
import link.agroculturescare.DiagnosisViewModel
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.scan.flow.ScanViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Единственное место, где UI встречается с графом. Живёт в androidApp, а не в shared, потому что
 * ViewModel к экрану привязывает Android (koin-android), а shared про Android-жизненный цикл не знает.
 *
 * Оба flow получают ленивые агрегаты UseCases: за use case'ами стоят
 * GemmaEngine (2.6 ГБ) и эмбеддер (118 МБ). ViewModel создаётся на главном потоке, поэтому
 * тяжёлые реализации разрешаются позже, на рабочем dispatcher.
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
            useCases = get<DiagnosisUseCases>()
        )
    }
    viewModel {
        AgentViewModel(
            useCases = get<AgentUseCases>(),
            progress = get<AgentProgressReader>()
        )
    }
    viewModel { ScanViewModel() }
}
