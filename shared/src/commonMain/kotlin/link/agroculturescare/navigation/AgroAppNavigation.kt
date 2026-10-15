package link.agroculturescare.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.background
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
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
import link.agroculturescare.AppStrings
import link.agroculturescare.greenhouse.resources.Res as GreenhouseRes
import link.agroculturescare.greenhouse.resources.greenhouse_tab
import link.agroculturescare.navigation.resources.Res as NavigationRes
import link.agroculturescare.navigation.resources.material_camera
import link.agroculturescare.navigation.resources.material_history
import link.agroculturescare.navigation.resources.material_yard
import link.agroculturescare.navigation.resources.material_search
import link.agroculturescare.navigation.resources.material_close
import link.agroculturescare.navigation.resources.navigation_agro_search
import link.agroculturescare.navigation.resources.navigation_close_search
import link.agroculturescare.navigation.resources.navigation_search_title
import link.agroculturescare.navigation.resources.navigation_recommendations_title
import link.agroculturescare.navigation.resources.navigation_back
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgroAppNavigation(entries: AppFlowEntries, controller: NavHostController = rememberNavController(),
    siteRequestId: String? = null, onSiteRequestConsumed: () -> Unit = {}) {
    val current by controller.currentBackStackEntryAsState()
    val agentOpen = current?.destination?.hierarchy?.any { it.hasRoute<AgentFlow>() } == true
    val agentRecommendations = current?.destination?.hasRoute<AgentRecommendationsDestination>() == true
    val onHistoryTab = current?.destination?.hierarchy?.any { it.hasRoute<HistoryFlow>() } == true
    val historyRecommendations = current?.destination?.hasRoute<HistoryRecommendationsDestination>() == true
    val standalone = agentOpen || historyRecommendations
    val onGreenhouseTab = current?.destination?.hierarchy?.any { it.hasRoute<GreenhouseFlow>() } == true

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(when {
                        agentRecommendations || historyRecommendations -> stringResource(NavigationRes.string.navigation_recommendations_title)
                        agentOpen -> stringResource(NavigationRes.string.navigation_search_title)
                        else -> "AgroAI"
                    }) },
                    actions = {
                        OutlinedIconButton(
                            modifier = Modifier.padding(end = 16.dp).size(40.dp),
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            onClick = {
                            if (standalone) controller.popBackStack() else controller.openAgentFlow()
                        }) {
                            Icon(
                                painterResource(if (standalone) NavigationRes.drawable.material_close
                                    else NavigationRes.drawable.material_search),
                                contentDescription = stringResource(when {
                                    agentRecommendations || historyRecommendations -> NavigationRes.string.navigation_back
                                    agentOpen -> NavigationRes.string.navigation_close_search
                                    else -> NavigationRes.string.navigation_agro_search
                                }),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (!standalone) NavigationBar {
                    NavigationBarItem(
                        selected = !onHistoryTab && !onGreenhouseTab,
                        onClick = { controller.openDiagnosisFlow() },
                        icon = { Icon(painterResource(NavigationRes.drawable.material_camera), contentDescription = null) },
                        label = { Text("Камера") }
                    )
                    NavigationBarItem(
                        selected = onHistoryTab,
                        onClick = { controller.openHistoryFlow() },
                        icon = { Icon(painterResource(NavigationRes.drawable.material_history), contentDescription = null) },
                        label = { Text(AppStrings.monitorTitle) }
                    )
                    NavigationBarItem(
                        selected = onGreenhouseTab,
                        onClick = { controller.openGreenhouseFlow() },
                        icon = { Icon(painterResource(NavigationRes.drawable.material_yard), contentDescription = null) },
                        label = { Text(stringResource(GreenhouseRes.string.greenhouse_tab)) }
                    )
                }
            }
        ) { padding ->
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .padding(padding).consumeWindowInsets(padding)
            ) {
                NavHost(
                    controller,
                    startDestination = DiagnosisFlow,
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None },
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = { ExitTransition.None },
                ) {
                    navigationGraph(controller, entries)
                }
            }
        }
    }
    LaunchedEffect(siteRequestId) {
        if (siteRequestId != null) {
            controller.openGreenhouseFlow()
            controller.getBackStackEntry<GreenhouseFlow>().savedStateHandle["site_push_refresh_request"] = siteRequestId
            onSiteRequestConsumed()
        }
    }
}

private fun NavGraphBuilder.navigationGraph(controller: NavHostController, entries: AppFlowEntries) {
    diagnosis(controller, entries)
    agent(controller, entries)
    history(controller, entries)
    greenhouse(controller, entries)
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
                controller.openAgentRecommendations(disease)
            }
        }
        composable<AgentRecommendationsDestination> { entry ->
            val route = entry.toRoute<AgentRecommendationsDestination>()
            val owner = remember(entry) { controller.getBackStackEntry<AgentFlow>() }
            entries.Diagnosis(owner, route.requestId, route.disease) {
                controller.popBackStack<AgentDestination>(inclusive = false)
            }
        }
    }
}

private fun NavGraphBuilder.history(controller: NavHostController, entries: AppFlowEntries) {
    navigation<HistoryFlow>(startDestination = HistoryDestination) {
        composable<HistoryDestination> { entry ->
            val owner = remember(entry) { controller.getBackStackEntry<HistoryFlow>() }
            entries.History(owner) { disease ->
                controller.openHistoryRecommendations(disease)
            }
        }
        composable<HistoryRecommendationsDestination> { entry ->
            val route = entry.toRoute<HistoryRecommendationsDestination>()
            val owner = remember(entry) { controller.getBackStackEntry<HistoryFlow>() }
            entries.Diagnosis(owner, route.requestId, route.disease) {
                controller.popBackStack<HistoryDestination>(inclusive = false)
            }
        }
    }
}

private fun NavGraphBuilder.greenhouse(controller: NavHostController, entries: AppFlowEntries) {
    navigation<GreenhouseFlow>(startDestination = GreenhouseDestination) {
        composable<GreenhouseDestination> { entry ->
            val owner = remember(entry) { controller.getBackStackEntry<GreenhouseFlow>() }
            val request by owner.savedStateHandle.getStateFlow<String?>("site_push_refresh_request", null).collectAsState()
            entries.Greenhouse(owner, request)
            LaunchedEffect(request) {
                if (request != null) owner.savedStateHandle["site_push_refresh_request"] = null
            }
        }
    }
}

internal fun NavHostController.openGreenhouseFlow() = navigate(GreenhouseFlow) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

internal fun NavHostController.openAgentFlow() = navigate(AgentFlow) {
    launchSingleTop = true
}

@OptIn(ExperimentalUuidApi::class)
private fun NavHostController.openAgentRecommendations(disease: String) {
    navigate(AgentRecommendationsDestination(Uuid.random().toString(), disease)) { launchSingleTop = true }
}

internal fun NavHostController.openDiagnosisFlow() = navigate(DiagnosisFlow) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

internal fun NavHostController.openHistoryFlow() = navigate(HistoryFlow) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@OptIn(ExperimentalUuidApi::class)
private fun NavHostController.openHistoryRecommendations(disease: String) {
    navigate(HistoryRecommendationsDestination(Uuid.random().toString(), disease)) { launchSingleTop = true }
}

@OptIn(ExperimentalUuidApi::class)
internal fun NavHostController.openDiagnosis(disease: String) {
    navigate(DiagnosisDestination(Uuid.random().toString(), disease)) { launchSingleTop = true }
}
