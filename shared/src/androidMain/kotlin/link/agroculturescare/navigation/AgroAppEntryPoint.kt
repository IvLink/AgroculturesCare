package link.agroculturescare.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavBackStackEntry
import link.agroculturescare.agent.flow.AgentDependenciesContainer
import link.agroculturescare.agent.flow.AgentEntryPoint
import link.agroculturescare.agent.flow.AgentExternalNavigator
import link.agroculturescare.diagnosis.flow.DiagnosisDependenciesContainer
import link.agroculturescare.diagnosis.flow.DiagnosisEntryPoint
import link.agroculturescare.diagnosis.flow.DiagnosisExternalNavigator
import link.agroculturescare.downloader.ModelDownloadManager
import link.agroculturescare.downloader.ModelDownloadScreen
import link.agroculturescare.downloader.ModelDownloadState
import link.agroculturescare.downloader.ModelDownloader
import link.agroculturescare.downloader.ModelManifest
import link.agroculturescare.monitor.ui.MonitorDependenciesContainer
import link.agroculturescare.monitor.ui.MonitorEntryPoint
import link.agroculturescare.monitor.ui.MonitorExternalNavigator
import link.agroculturescare.scan.flow.ScanDependenciesContainer
import link.agroculturescare.scan.flow.ScanEntryPoint
import link.agroculturescare.scan.flow.ScanExternalNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

private const val MANIFEST_URL =
    "https://pub-468f832052384377b93fc61afac2c978.r2.dev/manifest.json"

@Composable
fun AgroAppEntryPoint() {
    var modelsReady by remember { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    val downloadManager = remember { ModelDownloadManager(context) }

    LaunchedEffect(Unit) {
        modelsReady = withContext(Dispatchers.IO) {
            try {
                val manifest = fetchManifest(MANIFEST_URL)
                manifest.files.all { ModelDownloader.isPresent(context.filesDir, it) }
            } catch (_: Exception) {
                true // If manifest unreachable, assume models are present (offline)
            }
        }
    }

    when (modelsReady) {
        null -> { /* loading */ }
        false -> ModelDownloadScreen(downloadManager, MANIFEST_URL) { modelsReady = true }
        true -> AgroAppNavigation(AndroidFlowEntries)
    }
}

private suspend fun fetchManifest(url: String): ModelManifest {
    val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 10_000
    connection.connect()
    val text = connection.inputStream.bufferedReader().readText()
    connection.disconnect()
    return Json { ignoreUnknownKeys = true }.decodeFromString<ModelManifest>(text)
}

internal object AndroidFlowEntries : AppFlowEntries {
    @Composable
    override fun Scan(owner: NavBackStackEntry, onDisease: (String) -> Unit) {
        val navigator = remember(onDisease) { ScanExternalNavigator(onDisease) }
        val container = koinInject<ScanDependenciesContainer>(parameters = { parametersOf(navigator) })
        ScanEntryPoint(container, owner)
    }

    @Composable
    override fun Diagnosis(owner: NavBackStackEntry, requestId: String, disease: String, onReset: () -> Unit) {
        val navigator = remember(onReset) { DiagnosisExternalNavigator(onReset) }
        val container = koinInject<DiagnosisDependenciesContainer>(parameters = { parametersOf(navigator) })
        DiagnosisEntryPoint(container, owner, requestId, disease)
    }

    @Composable
    override fun Agent(owner: NavBackStackEntry, onDisease: (String) -> Unit) {
        val navigator = remember(onDisease) { AgentExternalNavigator(onDisease) }
        val container = koinInject<AgentDependenciesContainer>(parameters = { parametersOf(navigator) })
        AgentEntryPoint(container, owner)
    }

    @Composable
    override fun Monitor(owner: NavBackStackEntry, onDetectionTap: (String) -> Unit) {
        val navigator = remember(onDetectionTap) { MonitorExternalNavigator(onDetectionTap) }
        val container = koinInject<MonitorDependenciesContainer>(parameters = { parametersOf(navigator) })
        MonitorEntryPoint(container, owner)
    }
}
