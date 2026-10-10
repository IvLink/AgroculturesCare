package link.agroculturescare.history.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun HistoryEntryPoint(container: HistoryDependenciesContainer, owner: ViewModelStoreOwner) {
    val viewModel: HistoryViewModel = koinViewModel(viewModelStoreOwner = owner, parameters = { parametersOf(container) })
    val state by viewModel.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) viewModel.onRefresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    ProvideHistoryResources(container.resources) {
        HistoryScreen(state, viewModel::onUIEvent) { id, modifier -> ObservationThumbnail(id, container.useCases, modifier) }
    }
}
