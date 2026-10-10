package link.agroculturescare.agent.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModelStoreOwner
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import link.agroculturescare.AgentScreen

@Composable
fun AgentEntryPoint(container: AgentDependenciesContainer, owner: ViewModelStoreOwner) {
    val viewModel: AgentViewModel = koinViewModel(
        viewModelStoreOwner = owner,
        parameters = { parametersOf(container) },
    )
    val state by viewModel.state.collectAsState()
    val navigator by rememberUpdatedState(container.externalNavigator)
    AgentScreen(state, viewModel::onUIEvent,
        diseaseInput = { AgentDiseaseInput { navigator.diagnose(it) } })
}
