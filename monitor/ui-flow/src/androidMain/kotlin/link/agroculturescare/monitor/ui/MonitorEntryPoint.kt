package link.agroculturescare.monitor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import link.agroculturescare.monitor.domain.MonitorApi

class MonitorDependenciesContainer(val api: MonitorApi)

@Composable
fun MonitorEntryPoint(container: MonitorDependenciesContainer, owner: ViewModelStoreOwner) {
    val factory = remember(container) { viewModelFactory {
        initializer { MonitorViewModel(container.api) }
    } }
    val viewModel: MonitorViewModel = viewModel(viewModelStoreOwner = owner, factory = factory)
    val state by viewModel.state.collectAsState()
    MonitorScreen(state = state, onRefresh = viewModel::onRefresh)
}
