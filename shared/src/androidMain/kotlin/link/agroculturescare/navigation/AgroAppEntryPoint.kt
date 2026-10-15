package link.agroculturescare.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavBackStackEntry
import link.agroculturescare.agent.flow.AgentDependenciesContainer
import link.agroculturescare.agent.flow.AgentEntryPoint
import link.agroculturescare.agent.flow.AgentExternalNavigator
import link.agroculturescare.diagnosis.flow.DiagnosisDependenciesContainer
import link.agroculturescare.diagnosis.flow.DiagnosisEntryPoint
import link.agroculturescare.diagnosis.flow.DiagnosisExternalNavigator
import link.agroculturescare.downloader.ModelDownloadManager
import link.agroculturescare.downloader.ModelDownloadScreen
import link.agroculturescare.greenhouse.flow.GreenhouseDependenciesContainer
import link.agroculturescare.greenhouse.flow.GreenhouseEntryPoint
import link.agroculturescare.history.flow.HistoryDependenciesContainer
import link.agroculturescare.history.flow.HistoryEntryPoint
import link.agroculturescare.history.flow.HistoryExternalNavigator
import link.agroculturescare.permissions.flow.PermissionHost
import link.agroculturescare.scan.flow.ScanDependenciesContainer
import link.agroculturescare.scan.flow.ScanEntryPoint
import link.agroculturescare.scan.flow.ScanExternalNavigator
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

private const val MANIFEST_URL =
    "https://pub-468f832052384377b93fc61afac2c978.r2.dev/manifest.json"

@Composable
fun AgroAppEntryPoint(siteRequestId: String? = null, onSiteRequestConsumed: () -> Unit = {}) {
    var modelsReady by remember { mutableStateOf<Boolean?>(null) }
    val downloadManager = koinInject<ModelDownloadManager>()

    LaunchedEffect(downloadManager) {
        modelsReady = downloadManager.check(MANIFEST_URL)
    }

    PermissionHost {
        if (modelsReady == true) {
            AgroAppNavigation(AndroidFlowEntries, siteRequestId = siteRequestId, onSiteRequestConsumed = onSiteRequestConsumed)
        } else {
            ModelDownloadScreen(downloadManager, MANIFEST_URL) { modelsReady = true }
        }
    }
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
    override fun History(owner: NavBackStackEntry, onDisease: (String) -> Unit) {
        val navigator = remember(onDisease) { HistoryExternalNavigator(onDisease) }
        val container = koinInject<HistoryDependenciesContainer>(parameters = { parametersOf(navigator) })
        HistoryEntryPoint(container, owner)
    }

    @Composable
    override fun Greenhouse(owner: NavBackStackEntry) {
        Greenhouse(owner, null)
    }
    @Composable
    override fun Greenhouse(owner: NavBackStackEntry, notificationRequestId: String?) {
        val container = koinInject<GreenhouseDependenciesContainer>()
        GreenhouseEntryPoint(container, owner, notificationRequestId = notificationRequestId)
    }
}
