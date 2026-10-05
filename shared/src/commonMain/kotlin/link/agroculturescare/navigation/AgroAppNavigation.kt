package link.agroculturescare.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.serialization.Serializable
import link.agroculturescare.AppStrings
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable internal object DiagnosisFlow
@Serializable internal object ScanDestination
@Serializable internal data class DiagnosisDestination(val requestId: String, val disease: String)
@Serializable internal object AgentFlow
@Serializable internal object AgentDestination
@Serializable internal object MonitorFlow
@Serializable internal object MonitorDestination

/** Platform entries receive real back-stack owners; the common shell only connects routes. */
interface AppFlowEntries {
    @Composable fun Scan(owner: NavBackStackEntry, onDisease: (String) -> Unit)
    @Composable fun Diagnosis(owner: NavBackStackEntry, requestId: String, disease: String, onReset: () -> Unit)
    @Composable fun Agent(owner: NavBackStackEntry, onDisease: (String) -> Unit)
    @Composable fun Monitor(owner: NavBackStackEntry, onDetectionTap: (String) -> Unit)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgroAppNavigation(entries: AppFlowEntries, controller: NavHostController = rememberNavController()) {
    val current by controller.currentBackStackEntryAsState()
    val agentOpen = current?.destination?.hierarchy?.any { it.hasRoute<AgentFlow>() } == true
    val onMonitorTab = current?.destination?.hierarchy?.any { it.hasRoute<MonitorFlow>() } == true

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (agentOpen) "Вопрос или болезнь" else "AgroAI") },
                    actions = {
                        FilledIconButton(onClick = {
                            if (agentOpen) controller.openDiagnosisFlow() else controller.openAgentFlow()
                        }) { Text(if (agentOpen) "✕" else "?") }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = !onMonitorTab,
                        onClick = { controller.openDiagnosisFlow() },
                        icon = { Text("📷") },
                        label = { Text("Камера") }
                    )
                    NavigationBarItem(
                        selected = onMonitorTab,
                        onClick = { controller.openMonitorFlow() },
                        icon = { Text("📊") },
                        label = { Text("Мониторинг") }
                    )
                }
            }
        ) { padding ->
            Box(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            ) {
                NavHost(controller, startDestination = DiagnosisFlow) {
                    navigationGraph(controller, entries)
                }
            }
        }
    }
}

private fun NavGraphBuilder.navigationGraph(controller: NavHostController, entries: AppFlowEntries) {
    diagnosis(controller, entries)
    agent(controller, entries)
    monitor(controller, entries)
}

private fun NavGraphBuilder.diagnosis(controller: NavHostController, entries: AppFlowEntries) {
    navigation<DiagnosisFlow>(startDestination = ScanDestination) {
        composable<ScanDestination> { entry ->
            entries.Scan(entry) { controller.openDiagnosis(it) }
        }
        composable<DiagnosisDestination> { entry ->
            val route = entry.toRoute<DiagnosisDestination>()
            val owner = remember(entry) { controller.getBackStackEntry<DiagnosisFlow>() }
            entries.Diagnosis(owner, route.requestId, route.disease) {
                controller.popBackStack<ScanDestination>(inclusive = false)
            }
        }
    }
}

private fun NavGraphBuilder.agent(controller: NavHostController, entries: AppFlowEntries) {
    navigation<AgentFlow>(startDestination = AgentDestination) {
        composable<AgentDestination> { entry ->
            val owner = remember(entry) { controller.getBackStackEntry<AgentFlow>() }
            entries.Agent(owner) { disease ->
                controller.openDiagnosisFlow()
                controller.openDiagnosis(disease)
            }
        }
    }
}

private fun NavGraphBuilder.monitor(controller: NavHostController, entries: AppFlowEntries) {
    navigation<MonitorFlow>(startDestination = MonitorDestination) {
        composable<MonitorDestination> { entry ->
            val owner = remember(entry) { controller.getBackStackEntry<MonitorFlow>() }
            entries.Monitor(owner) { disease ->
                controller.openDiagnosisFlow()
                controller.openDiagnosis(disease)
            }
        }
    }
}

internal fun NavHostController.openAgentFlow() = navigate(AgentFlow) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

internal fun NavHostController.openDiagnosisFlow() = navigate(DiagnosisFlow) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

internal fun NavHostController.openMonitorFlow() = navigate(MonitorFlow) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@OptIn(ExperimentalUuidApi::class)
internal fun NavHostController.openDiagnosis(disease: String) {
    navigate(DiagnosisDestination(Uuid.random().toString(), disease)) { launchSingleTop = true }
}
