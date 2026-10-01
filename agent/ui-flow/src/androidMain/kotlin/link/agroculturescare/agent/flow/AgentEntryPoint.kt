package link.agroculturescare.agent.flow

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.AgentScreen
import link.agroculturescare.AgentUiState
import link.agroculturescare.agent.model.AgentUseCases

fun interface AgentExternalNavigator { fun diagnose(disease: String) }

class AgentDependenciesContainer(
    val useCases: AgentUseCases,
    val progress: AgentProgressReader,
    val externalNavigator: AgentExternalNavigator
)

@Composable
fun AgentEntryPoint(container: AgentDependenciesContainer, owner: ViewModelStoreOwner) {
    val factory = remember(container) { viewModelFactory {
        initializer { AgentViewModel(container.useCases, container.progress) }
    } }
    val viewModel: AgentViewModel = viewModel(viewModelStoreOwner = owner, factory = factory)
    val state by viewModel.state.collectAsState()
    val navigator by rememberUpdatedState(container.externalNavigator)
    Column(Modifier.fillMaxSize()) {
        if (state is AgentUiState.Idle) {
            AgentDiseaseInput { navigator.diagnose(it) }
        }
        AgentScreen(state, viewModel::onUIEvent, Modifier.weight(1f))
    }
}
