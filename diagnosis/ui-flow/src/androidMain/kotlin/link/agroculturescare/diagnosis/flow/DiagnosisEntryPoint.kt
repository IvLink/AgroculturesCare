package link.agroculturescare.diagnosis.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import link.agroculturescare.DiagnosisScreen
import link.agroculturescare.DiagnosisUIEvent
import link.agroculturescare.ScanPlaceholder
import link.agroculturescare.diagnosis.model.DiagnosisUseCases

fun interface DiagnosisExternalNavigator { fun reset() }

class DiagnosisDependenciesContainer(
    val useCases: DiagnosisUseCases,
    val externalNavigator: DiagnosisExternalNavigator
)

@Composable
fun DiagnosisEntryPoint(container: DiagnosisDependenciesContainer, owner: ViewModelStoreOwner,
    requestId: String, disease: String) {
    val factory = remember(container) { viewModelFactory {
        initializer { DiagnosisViewModel(createSavedStateHandle(), container.useCases) }
    } }
    val viewModel: DiagnosisViewModel = viewModel(viewModelStoreOwner = owner, factory = factory)
    val state by viewModel.state.collectAsState()
    val navigator by rememberUpdatedState(container.externalNavigator)
    LaunchedEffect(viewModel, requestId) { viewModel.onIncomingDiagnosis(requestId, disease) }
    DiagnosisScreen(state, onUIEvent = { event ->
        viewModel.onUIEvent(event)
        if (event == DiagnosisUIEvent.OnReset) navigator.reset()
    }, cameraPreview = { ScanPlaceholder() })
}
