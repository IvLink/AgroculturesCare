package link.agroculturescare.permissions.flow

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import link.agroculturescare.core.android.extensions.findActivity
import link.agroculturescare.permissions.model.PermissionProvider
import org.koin.compose.viewmodel.koinViewModel

internal val LocalPermissionRequester = staticCompositionLocalOf<PermissionProvider?> { null }

/** Register once above navigation, keeping the Activity Result launcher alive across tab changes. */
@Composable
fun PermissionHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val session: PermissionSessionViewModel = koinViewModel()
    val requester = remember(context, session) { AndroidPermissionRequester(context, session) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { requester.onResult() }
    DisposableEffect(requester, lifecycle, launcher) {
        requester.attach(context.findActivity()) { launcher.launch(it) }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> requester.onResume()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> requester.onBackground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); requester.detach() }
    }
    CompositionLocalProvider(LocalPermissionRequester provides requester, content = content)
}
