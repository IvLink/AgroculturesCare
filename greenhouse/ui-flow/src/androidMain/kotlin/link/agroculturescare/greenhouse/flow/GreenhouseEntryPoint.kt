package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelStoreOwner
import link.agroculturescare.permissions.flow.rememberPermissionDelegate
import link.agroculturescare.permissions.model.PermissionKind
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun GreenhouseEntryPoint(
    container: GreenhouseDependenciesContainer,
    owner: ViewModelStoreOwner,
    requestLocation: Boolean = true
) {
    val viewModel: GreenhouseViewModel = koinViewModel(
        viewModelStoreOwner = owner,
        parameters = { parametersOf(container) },
    )
    val state by viewModel.state.collectAsState()
    val permission = if (requestLocation) rememberPermissionDelegate(PermissionKind.LOCATION) {
        viewModel.onLocationPermission(it.isGranted)
    } else null
    ProvideGreenhouseResources(container.resources) {
        GreenhouseScreen(viewState = state, onAction = { event ->
            if (event == GreenhouseUIEvent.OnRequestLocation) {
                permission?.onRequest()
            } else viewModel.onUIEvent(event)
        })
    }
}
