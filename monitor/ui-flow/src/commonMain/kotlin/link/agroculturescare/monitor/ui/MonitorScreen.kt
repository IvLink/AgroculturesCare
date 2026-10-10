package link.agroculturescare.monitor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import link.agroculturescare.AppStrings
import link.agroculturescare.monitor.model.Detection
import kotlin.time.Clock

/** Monitoring screen: shows detection events from the Pi. */
@Composable
fun MonitorScreen(
    state: MonitorState,
    onRefresh: () -> Unit,
    onDetectionTap: (String) -> Unit = {}
) {
    when (state) {
        is MonitorState.Loading -> LoadingView()
        is MonitorState.Loaded -> DetectionList(state.detections, onRefresh, onDetectionTap)
        is MonitorState.Error -> ErrorView(state.message, onRefresh)
    }
}

@Composable
private fun LoadingView() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(AppStrings.monitorLoading, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ErrorView(message: String, onRefresh: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(AppStrings.monitorError, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(8.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRefresh) { Text(AppStrings.modelRetry) }
    }
}

@Composable
private fun DetectionList(detections: List<Detection>, onRefresh: () -> Unit, onDetectionTap: (String) -> Unit) {
    if (detections.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(AppStrings.monitorEmpty, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRefresh) { Text(AppStrings.monitorRefresh) }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(AppStrings.monitorTitle, style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onRefresh) { Text(AppStrings.monitorRefresh) }
            }
        }
        item {
            Text(AppStrings.monitorDemo, modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(detections) { detection ->
            DetectionCard(detection, onDetectionTap)
        }
    }
}

@Composable
private fun DetectionCard(detection: Detection, onDetectionTap: (String) -> Unit) {
    val topDisease = detection.boxes.maxByOrNull { it.confidence }?.className ?: return
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        onClick = { onDetectionTap(diseaseLabel(topDisease)) }
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Куст #${detection.plantId ?: "?"}",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = formatTime(detection.timestamp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            detection.boxes.forEach { box ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = diseaseLabel(box.className),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "${(box.confidence * 100).toInt()}%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (box.confidence > 0.8f) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun diseaseLabel(className: String): String = when (className) {
    "healthy" -> "Здоровый"
    "late_blight" -> "Фитофтороз"
    "early_blight" -> "Альтернариоз"
    "leaf_mold" -> "Кладоспориоз"
    "septoria_leaf_spot" -> "Септориоз"
    else -> className
}

private fun formatTime(timestamp: Long): String {
    val diff = Clock.System.now().toEpochMilliseconds() - timestamp
    return when {
        diff < 60_000 -> "только что"
        diff < 3_600_000 -> "${diff / 60_000} мин назад"
        diff < 86_400_000 -> "${diff / 3_600_000} ч назад"
        else -> "${diff / 86_400_000} дн назад"
    }
}
