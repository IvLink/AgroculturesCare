package link.agroculturescare.permissions

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import link.agroculturescare.permissions.flow.PermissionHost
import link.agroculturescare.permissions.flow.PermissionSessionViewModel
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.viewmodel.koinViewModel

/** Test APK only: real host/delegate/usecases/session, minimal navigation, no feature/native graph. */
class PermissionIntegrationActivity : ComponentActivity() {
    private val state get() = checkNotNull(PermissionIntegrationTestSession.state)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = state
        state.prepare(applicationContext)
        state.rootStore.set(viewModelStore)
        // findActivity must traverse this wrapper; the requester must normalize to the app stand-in.
        val uiContext = object : ContextWrapper(this) {
            override fun getApplicationContext(): Context = state.application
        }
        setContent {
            KoinIsolatedContext(state.container) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides state.registry,
                    LocalContext provides uiContext,
                ) {
                    val session: PermissionSessionViewModel = koinViewModel()
                    SideEffect { state.rootSession.set(session) }
                    MaterialTheme {
                        // The host stays at Activity scope, outside destination-specific owners.
                        PermissionHost { PermissionIntegrationContent(state) }
                    }
                }
            }
        }
    }

    override fun shouldShowRequestPermissionRationale(permission: String): Boolean = permission in state.rationale

    override fun startActivity(intent: Intent) {
        check(intent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
            "Permission fixture refuses to start a real external Activity"
        }
        state.settings += Intent(intent)
    }
}
