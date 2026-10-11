package link.agroculturescare.permissions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import link.agroculturescare.permissions.flow.rememberPermissionDelegate
import link.agroculturescare.permissions.model.PermissionKind

@Composable
internal fun PermissionIntegrationContent(state: PermissionIntegrationState) {
    val navigation = rememberNavController()
    Column {
        Row {
            Button(onClick = { navigation.navigate("camera") }, modifier = Modifier.testTag("navigate-camera")) { Text("Camera") }
            Button(onClick = { navigation.navigate("other") }, modifier = Modifier.testTag("navigate-other")) { Text("Other") }
        }
        NavHost(navigation, startDestination = state.startRoute) {
            composable("camera") { entry ->
                SideEffect { state.destinationStore.set(entry.viewModelStore) }
                Column {
                    PermissionIntegrationProbe(state, "first", PermissionKind.CAMERA)
                    if (state.twins) PermissionIntegrationProbe(state, "second", PermissionKind.CAMERA)
                }
            }
            composable("location") { entry ->
                SideEffect { state.destinationStore.set(entry.viewModelStore) }
                PermissionIntegrationProbe(state, "first", PermissionKind.LOCATION)
            }
            composable("other") { Text("Unrelated destination", Modifier.testTag("other-destination")) }
        }
    }
}

@Composable
private fun PermissionIntegrationProbe(state: PermissionIntegrationState, id: String, kind: PermissionKind) {
    val delegate = rememberPermissionDelegate(kind, automaticRequest = state.automatic) {
        state.deliveries += PermissionIntegrationState.Delivery(id, it)
    }
    Column {
        Text("${delegate.result.status}:${delegate.result.locationAccuracy ?: "NONE"}", Modifier.testTag("status-$id"))
        Button(onClick = delegate::onRequest, modifier = Modifier.testTag("request-$id")) { Text("Request $id") }
    }
}
