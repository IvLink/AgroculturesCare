package link.agroculturescare.downloader

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import link.agroculturescare.core.error.runCatchingCancellable
import kotlin.coroutines.coroutineContext

class ModelDownloadManager(
    private val targetDir: File,
    private val manifestSource: ModelManifestSource,
    private val downloader: ModelDownloader,
) {
    private val mutableState = MutableStateFlow<ModelDownloadState>(ModelDownloadState.Idle)
    val state = mutableState.asStateFlow()
    private val mutex = Mutex()
    private var activeManifest: ModelManifest? = null
    private val cacheFile get() = File(targetDir, "model-manifest.json")

    /** An unreachable manifest is not proof that models exist. Offline startup requires verified cached metadata/files. */
    suspend fun check(manifestUrl: String): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                runCatchingCancellable {
                    mutableState.value = ModelDownloadState.CheckingManifest
                    val manifest = resolveManifest(manifestUrl)
                    manifest.files.all { file ->
                        coroutineContext.ensureActive()
                        mutableState.value = ModelDownloadState.Verifying(file.key)
                        ModelDownloader.isPresent(targetDir, file)
                    }
                }.fold(
                    onSuccess = { ready ->
                        mutableState.value = if (ready) ModelDownloadState.Complete else ModelDownloadState.Idle
                        ready
                    },
                    onFailure = { failure ->
                        mutableState.value = ModelDownloadState.Error("manifest", failure.message ?: "Manifest unavailable")
                        false
                    },
                )
            } catch (cancelled: CancellationException) {
                mutableState.value = ModelDownloadState.Idle
                throw cancelled
            }
        }
    }

    suspend fun downloadMissing(manifestUrl: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            var currentFile = "manifest"
            try {
                runCatchingCancellable {
                    mutableState.value = ModelDownloadState.CheckingManifest
                    val manifest = activeManifest ?: resolveManifest(manifestUrl)
                    for (file in manifest.files.sortedBy { it.size }) {
                        currentFile = file.key
                        coroutineContext.ensureActive()
                        mutableState.value = ModelDownloadState.Verifying(file.key)
                        if (ModelDownloader.isPresent(targetDir, file)) continue
                        downloader.download(manifest.base_url, file, targetDir) { downloaded, total ->
                            mutableState.value = ModelDownloadState.Downloading(
                                fileName = file.key,
                                progress = downloaded.toFloat() / total,
                                downloaded = downloaded,
                                total = total,
                            )
                        }
                    }
                }.onSuccess {
                    mutableState.value = ModelDownloadState.Complete
                }.onFailure { failure ->
                    mutableState.value = ModelDownloadState.Error(currentFile, failure.message ?: "Download failed")
                }
            } catch (cancelled: CancellationException) {
                mutableState.value = ModelDownloadState.Idle
                throw cancelled
            }
        }
    }

    private suspend fun resolveManifest(url: String): ModelManifest {
        val manifest = runCatchingCancellable {
            manifestSource.fetch(url)
        }.getOrElse { failure ->
            if (!cacheFile.isFile) throw failure
            manifestSource.decode(cacheFile.readText())
        }
        targetDir.mkdirs()
        cacheFile.writeText(manifestSource.encode(manifest))
        activeManifest = manifest
        return manifest
    }
}
