package link.agroculturescare.greenhouse.flow

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun PushCard(state: GreenhouseViewState, onAction: (GreenhouseUIEvent) -> Unit) {
    val status = state.pushStatus ?: return
    val resources = LocalGreenhouseResources.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(resources.pushTitle.getString(), style = MaterialTheme.typography.titleMedium)
            Text((if (state.hasAccessEnrollment && !state.siteAuthorized) resources.accessRequired else resources.pushStatus(status)).getString())
            if (status.syncPending) Text(resources.pushSyncPending.getString())
            state.pushError?.let { Text(resources.pushError(it).getString(), color = MaterialTheme.colorScheme.error) }
            if (status.supported && !status.paired && !state.hasAccessEnrollment) {
                Text(resources.pushPairingHint.getString(), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = state.pairingCode, onValueChange = { onAction(GreenhouseUIEvent.OnPairingCodeChanged(it)) },
                    enabled = !state.isPushBusy, singleLine = true, label = { Text(resources.pushCode.getString()) })
            }
            if (state.isPushBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status.supported && (!status.enabled || !status.permissionGranted)) TextButton(
                    enabled = !state.isPushBusy && (if (state.hasAccessEnrollment) state.siteAuthorized else status.paired || state.pairingCode.length == 8),
                    onClick = { onAction(GreenhouseUIEvent.OnEnablePush) }) { Text(resources.pushEnable.getString()) }
                if (status.paired && (status.enabled || status.syncPending)) TextButton(enabled = !state.isPushBusy,
                    onClick = { onAction(GreenhouseUIEvent.OnDisablePush) }) { Text(resources.pushDisable.getString()) }
            }
            Text(resources.pushHint.getString(), style = MaterialTheme.typography.bodySmall)
        }
    }
}
