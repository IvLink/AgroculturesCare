package link.agroculturescare.downloader

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Orchestrates model downloads: fetch manifest, check what's missing, download in order.
 *
 * All heavy work runs on [Dispatchers.IO]. State is exposed as [StateFlow] for UI observation.
 */
class ModelDownloadManager(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<ModelDownloadState>(ModelDownloadState.Idle)
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    private val targetDir: File get() = context.filesDir

    suspend fun downloadMissing(manifestUrl: String) = withContext(Dispatchers.IO) {
        try {
            _state.value = ModelDownloadState.CheckingManifest
            val manifest = fetchManifest(manifestUrl)

            // Sort: smallest first so quick wins appear fast
            val missing = manifest.files
                .filter { !ModelDownloader.isPresent(targetDir, it) }
                .sortedBy { it.size }

            if (missing.isEmpty()) {
                _state.value = ModelDownloadState.Complete
                return@withContext
            }

            for (file in missing) {
                _state.value = ModelDownloadState.Verifying(file.key)
                try {
                    ModelDownloader.download(manifest.base_url, file, targetDir) { downloaded, total ->
                        _state.value = ModelDownloadState.Downloading(
                            fileName = file.key,
                            progress = if (total > 0) downloaded.toFloat() / total else 0f,
                            downloaded = downloaded,
                            total = total
                        )
                    }
                } catch (e: Exception) {
                    _state.value = ModelDownloadState.Error(file.key, e.message ?: "Unknown error")
                    return@withContext
                }
            }

            _state.value = ModelDownloadState.Complete
        } catch (e: Exception) {
            _state.value = ModelDownloadState.Error("manifest", e.message ?: "Failed to fetch manifest")
        }
    }

    private suspend fun fetchManifest(url: String): ModelManifest = withContext(Dispatchers.IO) {
        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.connect()
        val text = connection.inputStream.bufferedReader().readText()
        connection.disconnect()
        json.decodeFromString<ModelManifest>(text)
    }
}
