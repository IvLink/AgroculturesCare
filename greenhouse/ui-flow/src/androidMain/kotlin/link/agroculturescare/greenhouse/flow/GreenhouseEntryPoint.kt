package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import link.agroculturescare.permissions.flow.rememberPermissionDelegate
import link.agroculturescare.permissions.model.PermissionKind
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun GreenhouseEntryPoint(
    container: GreenhouseDependenciesContainer,
    owner: ViewModelStoreOwner,
    requestLocation: Boolean = true,
    notificationRequestId: String? = null,
) {
    val viewModel: GreenhouseViewModel = koinViewModel(
        viewModelStoreOwner = owner,
        parameters = { parametersOf(container) },
    )
    val state by viewModel.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.onPushStatusRefresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(notificationRequestId) { if (notificationRequestId != null) viewModel.onNotificationRequested() }
    val permission = if (requestLocation) rememberPermissionDelegate(PermissionKind.LOCATION) {
        viewModel.onLocationPermission(it.isGranted)
    } else null
    val notifications = if (container.pushUseCases != null) rememberPermissionDelegate(PermissionKind.NOTIFICATIONS, automaticRequest = false) {
        viewModel.onPushPermission(it.isGranted)
    } else null
    ProvideGreenhouseResources(container.resources) {
        GreenhouseScreen(viewState = state, onAction = { event ->
            if (event == GreenhouseUIEvent.OnEnablePush) {
                if (viewModel.onBeginPushPermission()) notifications?.onRequest()
            } else if (event == GreenhouseUIEvent.OnRequestLocation) {
                permission?.onRequest()
            } else viewModel.onUIEvent(event)
        })
    }
}
