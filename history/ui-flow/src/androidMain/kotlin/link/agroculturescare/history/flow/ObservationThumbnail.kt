package link.agroculturescare.history.flow

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import link.agroculturescare.history.model.HistoryUseCases
import link.agroculturescare.core.error.rethrowIfUnrecoverable

/** Platform image bridge; the common screen only renders a slot and owns no storage I/O. */
@Composable
internal fun ObservationThumbnail(id: String, useCases: HistoryUseCases, modifier: Modifier) {
    val image by produceState<Pair<Boolean, ImageBitmap?>>(true to null, id, useCases) {
        val decoded = withContext(Dispatchers.IO) {
            try {
                useCases.thumbnail.execute(id).onFailure { it.rethrowIfUnrecoverable() }.getOrNull()?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            } catch (failure: Exception) {
                failure.rethrowIfUnrecoverable()
                null // An unavailable optional thumbnail must not crash the history composition.
            }
        }
        value = false to decoded
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        val bitmap = image.second
        when {
            image.first -> CircularProgressIndicator(Modifier.size(20.dp))
            bitmap != null -> Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else -> Text(LocalHistoryResources.current.thumbnailMissing.getString(), style = MaterialTheme.typography.labelSmall)
        }
    }
}
