package link.agroculturescare.monitor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModelStoreOwner
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun MonitorEntryPoint(container: MonitorDependenciesContainer, owner: ViewModelStoreOwner) {
    val viewModel: MonitorViewModel = koinViewModel(
        viewModelStoreOwner = owner,
        parameters = { parametersOf(container) },
    )
    val state by viewModel.state.collectAsState()
    val navigator by rememberUpdatedState(container.externalNavigator)
    MonitorScreen(
        state = state,
        onRefresh = viewModel::onRefresh,
        onDetectionTap = { disease -> navigator.diagnose(disease) }
    )
}
