package link.agroculturescare.history.flow

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import link.agroculturescare.history.model.ObservationPeriod
import link.agroculturescare.history.model.ObservationResult

@Composable
internal fun HistoryScreen(
    viewState: HistoryViewState,
    onAction: (HistoryUIEvent) -> Unit,
    thumbnail: @Composable (String, Modifier) -> Unit,
) {
    val resources = LocalHistoryResources.current
    Scaffold(topBar = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(resources.title.getString(), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = { onAction(HistoryUIEvent.OnRefresh) }, enabled = !viewState.isLoading) {
                Text(resources.refresh.getString())
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            HistoryFilters(viewState, onAction)
            viewState.uiError?.let { error ->
                Text(resources.error(error).getString(), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.error)
            }
            viewState.blockingError?.let { error ->
                Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(resources.error(error).getString(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { onAction(HistoryUIEvent.OnRefresh) }) { Text(resources.refresh.getString()) }
                }
            }
            AnimatedContent(
                targetState = viewState.isLoading && viewState.observations.isEmpty(),
                transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "history-loading",
            ) { loading ->
                if (viewState.blockingError != null) Unit
                else if (loading) HistorySkeleton() else HistoryContent(viewState, onAction, thumbnail)
            }
        }
    }
    viewState.deleteConfirmation?.let {
        AlertDialog(
            onDismissRequest = { onAction(HistoryUIEvent.OnCancelDelete) },
            title = { Text(resources.deleteTitle.getString()) }, text = { Text(resources.deleteHint.getString()) },
            confirmButton = { TextButton(onClick = { onAction(HistoryUIEvent.OnConfirmDelete) }) { Text(resources.delete.getString()) } },
            dismissButton = { TextButton(onClick = { onAction(HistoryUIEvent.OnCancelDelete) }) { Text(resources.cancel.getString()) } },
        )
    }
}

@Composable
private fun HistoryFilters(state: HistoryViewState, onAction: (HistoryUIEvent) -> Unit) {
    val resources = LocalHistoryResources.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(resources.periodTitle.getString(), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ObservationPeriod.entries.forEach { period ->
                FilterChip(selected = state.period == period,
                    onClick = { onAction(HistoryUIEvent.OnPeriodSelected(period)) }, label = { Text(resources.period(period).getString()) })
            }
        }
        Text(resources.resultTitle.getString(), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = state.result == null, onClick = { onAction(HistoryUIEvent.OnResultSelected(null)) },
                label = { Text(resources.allResults.getString()) })
            ObservationResult.entries.forEach { result ->
                FilterChip(selected = state.result == result,
                    onClick = { onAction(HistoryUIEvent.OnResultSelected(result)) }, label = { Text(resources.result(result).getString()) })
            }
        }
    }
}

@Composable
private fun HistoryContent(state: HistoryViewState, onAction: (HistoryUIEvent) -> Unit, thumbnail: @Composable (String, Modifier) -> Unit) {
    val resources = LocalHistoryResources.current
    if (state.observations.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text((if (state.period != ObservationPeriod.ALL || state.result != null) resources.filteredEmpty else resources.empty).getString())
            Spacer(Modifier.height(12.dp))
            Text(resources.emptyHint.getString(), style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(state.observations, key = { it.id }) { observation ->
                ObservationCard(observation, state.deletingId == observation.id,
                    !state.isLoading && state.deletingId == null, onAction, thumbnail)
            }
            if (state.observations.size == 200) item { Text(resources.listLimit.getString(), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun ObservationCard(observation: HistoryObservationUiModel, deleting: Boolean, actionsEnabled: Boolean,
    onAction: (HistoryUIEvent) -> Unit, thumbnail: @Composable (String, Modifier) -> Unit) {
    val resources = LocalHistoryResources.current
    val rejected = observation.result == ObservationResult.INPUT_REJECTED
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                thumbnail(observation.id, Modifier.size(80.dp).clip(MaterialTheme.shapes.medium))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (rejected) resources.rejectedTitle.getString()
                        else observation.diseaseName ?: resources.result(observation.result).getString(),
                        style = MaterialTheme.typography.titleMedium)
                    Text(observation.capturedAt, style = MaterialTheme.typography.bodySmall)
                    if (!rejected) observation.confidencePercent?.let {
                        Text(resources.confidence.getString(it), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (observation.result == ObservationResult.DISEASE_CANDIDATE) {
                Text(resources.candidateHint.getString(), style = MaterialTheme.typography.bodySmall)
            }
            if (rejected) Text(resources.rejectedHint.getString(), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (observation.result == ObservationResult.DISEASE_CANDIDATE) TextButton(
                    enabled = actionsEnabled, onClick = { onAction(HistoryUIEvent.OnRecommendations(observation.id)) },
                ) { Text(resources.recommendations.getString()) }
                TextButton(enabled = actionsEnabled, onClick = { onAction(HistoryUIEvent.OnRequestDelete(observation.id)) }) {
                    Text(resources.delete.getString(), color = MaterialTheme.colorScheme.error)
                }
                if (deleting) CircularProgressIndicator(Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun HistorySkeleton() {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) {
            Card(Modifier.fillMaxWidth().height(160.dp)) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest))
            }
        }
    }
}
