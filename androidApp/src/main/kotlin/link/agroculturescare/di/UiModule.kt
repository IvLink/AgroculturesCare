package link.agroculturescare.di

import link.agroculturescare.AgentViewModel
import link.agroculturescare.DiagnosisViewModel
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module

/**
 * Единственное место, где UI встречается с графом. Живёт в androidApp, а не в shared, потому что
 * ViewModel к экрану привязывает Android (koin-android), а shared про Android-жизненный цикл не знает.
 *
 * Use case'ы передаются провайдерами, а не значениями: за ними стоят GemmaEngine (2.6 ГБ) и
 * эмбеддер (118 МБ), а ViewModel создаётся на главном потоке. См. AgentViewModel.
 */
val uiModule = module {
    viewModel {
        DiagnosisViewModel(
            prepareKnowledge = { get() },
            askKnowledge = { get() },
            searchWeb = { get() },
            calculateDose = { get() }
        )
    }
    viewModel {
        AgentViewModel(
            prepareKnowledge = { get() },
            askAgent = { get() },
            progress = get()
        )
    }
}
