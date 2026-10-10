package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelStoreOwner
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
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
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permissions = arrayOf(
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION
    )
    var requestedBefore by rememberSaveable { mutableStateOf(false) }
    fun hasPermission() = permissions.any {
        ContextCompat.checkSelfPermission(
            context,
            it
        ) == PackageManager.PERMISSION_GRANTED
    }

    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.onLocationPermission(hasPermission())
        }
    LaunchedEffect(owner) {
        if (requestLocation) {
            if (hasPermission()) viewModel.onLocationPermission(true) else {
                requestedBefore = true
                launcher.launch(permissions)
            }
        }
    }
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (requestLocation && event == Lifecycle.Event.ON_RESUME) {
                val status = viewModel.state.value.locationStatus
                if (hasPermission() && status == GreenhouseLocationStatus.PERMISSION_DENIED) viewModel.onLocationPermission(
                    true
                )
                else if (!hasPermission() && status == GreenhouseLocationStatus.READY) viewModel.onLocationPermission(
                    false
                )
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    ProvideGreenhouseResources(container.resources) {
        GreenhouseScreen(viewState = state, onAction = { event ->
            if (event == GreenhouseUIEvent.OnRequestLocation) {
                if (hasPermission()) viewModel.onLocationPermission(true)
                else if (requestedBefore && context.activity()
                        ?.let { activity ->
                            permissions.none(activity::shouldShowRequestPermissionRationale)
                        } == true
                ) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                    )
                } else {
                    requestedBefore = true
                    launcher.launch(permissions)
                }
            } else viewModel.onUIEvent(event)
        })
    }
}

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
