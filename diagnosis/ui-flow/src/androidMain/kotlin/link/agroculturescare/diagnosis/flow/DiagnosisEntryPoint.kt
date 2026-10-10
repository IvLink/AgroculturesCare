package link.agroculturescare.diagnosis.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModelStoreOwner
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import link.agroculturescare.DiagnosisScreen
import link.agroculturescare.DiagnosisUIEvent
import link.agroculturescare.ScanPlaceholder

@Composable
fun DiagnosisEntryPoint(container: DiagnosisDependenciesContainer, owner: ViewModelStoreOwner,
    requestId: String, disease: String) {
    val viewModel: DiagnosisViewModel = koinViewModel(
        viewModelStoreOwner = owner,
        parameters = { parametersOf(container) },
    )
    val state by viewModel.state.collectAsState()
    val navigator by rememberUpdatedState(container.externalNavigator)
    LaunchedEffect(viewModel, requestId) { viewModel.onIncomingDiagnosis(requestId, disease) }
    DiagnosisScreen(state, onUIEvent = { event ->
        viewModel.onUIEvent(event)
        if (event == DiagnosisUIEvent.OnReset) navigator.reset()
    }, cameraPreview = { ScanPlaceholder() })
}
