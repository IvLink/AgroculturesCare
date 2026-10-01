package link.agroculturescare.di

import link.agroculturescare.scan.flow.ScanViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Оставшаяся регистрация Scan до переноса её в feature wiring.
 * Agent/Diagnosis ViewModel регистрируются в собственных ui-flow.
 */
val uiModule = module {
    viewModel { ScanViewModel() }
}
