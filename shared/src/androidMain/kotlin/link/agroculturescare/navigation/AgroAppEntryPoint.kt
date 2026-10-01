package link.agroculturescare.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.NavBackStackEntry
import link.agroculturescare.agent.flow.AgentDependenciesContainer
import link.agroculturescare.agent.flow.AgentEntryPoint
import link.agroculturescare.agent.flow.AgentExternalNavigator
import link.agroculturescare.diagnosis.flow.DiagnosisDependenciesContainer
import link.agroculturescare.diagnosis.flow.DiagnosisEntryPoint
import link.agroculturescare.diagnosis.flow.DiagnosisExternalNavigator
import link.agroculturescare.scan.flow.ScanDependenciesContainer
import link.agroculturescare.scan.flow.ScanEntryPoint
import link.agroculturescare.scan.flow.ScanExternalNavigator
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

@Composable
fun AgroAppEntryPoint() {
    AgroAppNavigation(AndroidFlowEntries)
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
}
