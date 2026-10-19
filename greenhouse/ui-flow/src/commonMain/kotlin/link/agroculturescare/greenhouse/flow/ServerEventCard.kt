package link.agroculturescare.greenhouse.flow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import link.agroculturescare.greenhouse.model.ServerEventDataQuality

@Composable
internal fun ServerEventCard(event: ServerGreenhouseEventUiModel) {
    val resources = LocalGreenhouseResources.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(resources.serverEventTitle(event.rule).getString(), style = MaterialTheme.typography.titleSmall)
            Text(resources.serverEventState(event.state).getString())
            if (event.quality == ServerEventDataQuality.UNKNOWN) Text(resources.serverEventUnknown.getString(), color = MaterialTheme.colorScheme.error)
            Text(resources.serverEventStarted.getString(event.startedAt))
            Text(resources.serverEventActivated.getString(event.activatedAt))
            event.recoveredAt?.let { Text(resources.serverEventRecovered.getString(it)) }
            event.metric?.let { metric ->
                Text(resources.serverEventLast.getString(event.lastMeasuredAt, resources.eventValue(metric, event.lastValue)),
                    style = MaterialTheme.typography.bodySmall)
                Text(resources.serverEventThreshold(event.rule).getString(resources.eventValue(metric, event.threshold), event.activationSeconds),
                    style = MaterialTheme.typography.bodySmall)
                Text(resources.serverEventRecoveryThreshold(event.rule).getString(resources.eventValue(metric, event.recoveryThreshold), event.recoverySeconds),
                    style = MaterialTheme.typography.bodySmall)
            } ?: Text(resources.usbEventHint.getString(event.activationSeconds, event.recoverySeconds), style = MaterialTheme.typography.bodySmall)
        }
    }
}
