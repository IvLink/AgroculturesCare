package link.agroculturescare.greenhouse.flow

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun SiteAccessCard(state: GreenhouseViewState, onAction: (GreenhouseUIEvent) -> Unit) {
    val resources = LocalGreenhouseResources.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(resources.accessTitle.getString(), style = MaterialTheme.typography.titleMedium)
            Text((if (state.siteAuthorized) resources.accessAuthorized else resources.accessHint).getString())
            if (!state.siteAuthorized) {
                OutlinedTextField(value = state.accessCode, onValueChange = { onAction(GreenhouseUIEvent.OnAccessCodeChanged(it)) },
                    singleLine = true, enabled = !state.isAccessBusy, visualTransformation = PasswordVisualTransformation(),
                    label = { Text(resources.pushCode.getString()) })
                TextButton(enabled = !state.isAccessBusy && state.accessCode.length == 8,
                    onClick = { onAction(GreenhouseUIEvent.OnPairSite) }) { Text(resources.accessPair.getString()) }
            }
            if (state.isAccessBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.accessError?.let { Text(resources.accessError(it).getString(), color = MaterialTheme.colorScheme.error) }
        }
    }
}
