package link.agroculturescare.error

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource

/** Screens place blocking feedback instead of content, warnings alongside retained content. */
@Composable
fun UIErrorFeedback(error: UIError, onRetry: (() -> Unit)?, modifier: Modifier = Modifier, onDismiss: (() -> Unit)? = null) {
    val resources = LocalUIErrorResources.current
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(resources.title(error.key)), style = MaterialTheme.typography.titleMedium)
            Text(resources.description(error.key)?.let { stringResource(it) }
                ?: error.message.takeIf(String::isNotBlank) ?: stringResource(resources.unknown))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onRetry?.let { TextButton(onClick = it) { Text(stringResource(resources.retry)) } }
                onDismiss?.let { TextButton(onClick = it) { Text(stringResource(resources.dismiss)) } }
            }
        }
    }
}
