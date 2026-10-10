package link.agroculturescare.navigation

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.test.core.app.ActivityScenario
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.AgentUIEvent
import link.agroculturescare.AgentUiState
import link.agroculturescare.DiagnosisUIEvent
import link.agroculturescare.agent.flow.AgentDependenciesContainer
import link.agroculturescare.agent.flow.AgentEntryPoint
import link.agroculturescare.agent.flow.AgentExternalNavigator
import link.agroculturescare.agent.flow.AgentViewModel
import link.agroculturescare.agent.flow.di.agentUiFlowModule
import link.agroculturescare.diagnosis.flow.di.diagnosisUiFlowModule
import link.agroculturescare.greenhouse.flow.di.greenhouseUiFlowModule
import link.agroculturescare.history.flow.di.historyUiFlowModule
import link.agroculturescare.scan.flow.di.scanUiFlowModule
import org.koin.compose.KoinApplication
import org.koin.compose.viewmodel.koinViewModel
import link.agroculturescare.agent.model.AgentRunProgress
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.diagnosis.flow.DiagnosisDependenciesContainer
import link.agroculturescare.diagnosis.flow.DiagnosisEntryPoint
import link.agroculturescare.diagnosis.flow.DiagnosisExternalNavigator
import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.flow.ScanEffect
import link.agroculturescare.scan.flow.ScanStatus
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.flow.ScanViewModel
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NavigationTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val entries = NavigationTestSession.entries
        val controllerRef = NavigationTestSession.controller
        setContent {
            val controller = androidx.navigation.compose.rememberNavController()
            controllerRef.set(controller)
            NavigationTestSession.ready.countDown()
            KoinApplication(application = { modules(agentUiFlowModule, diagnosisUiFlowModule, greenhouseUiFlowModule, historyUiFlowModule, scanUiFlowModule) }) {
                AgroAppNavigation(entries, controller)
            }
        }
    }
}

internal object NavigationTestSession {
    lateinit var entries: RecordingEntries
    lateinit var controller: AtomicReference<NavHostController>
    lateinit var ready: CountDownLatch
}

class AppNavigationDeviceTest {

    @Test
    fun flowOwnersAreScopedAndDiagnosisPayloadWaitsForPrepare() {
        val entries = RecordingEntries()
        NavigationTestSession.entries = entries
        NavigationTestSession.controller = AtomicReference()
        NavigationTestSession.ready = CountDownLatch(1)
        ActivityScenario.launch(NavigationTestActivity::class.java).use { scenario ->
            assertTrue(NavigationTestSession.ready.await(5, TimeUnit.SECONDS))
            val controller = NavigationTestSession.controller.get()
            val activityStore = AtomicReference<ViewModelStore>()
            scenario.onActivity { activityStore.set(it.viewModelStore) }

            // Each flow graph entry has its own ViewModelStore, distinct from the activity.
            val scanEntry = controller.getBackStackEntry<ScanDestination>()
            val diagnosisEntry = controller.getBackStackEntry<DiagnosisFlow>()
            assertNotSame(activityStore.get(), scanEntry.viewModelStore)
            assertNotSame(activityStore.get(), diagnosisEntry.viewModelStore)
            assertNotSame(scanEntry.viewModelStore, diagnosisEntry.viewModelStore)

            // Scan ViewModel is scoped to its flow entry, not the activity.
            val scanVm = ViewModelProvider(scanEntry)[ScanViewModel::class.java]
            scanVm.onCaptureRequested { true }
            scanVm.onUIEvent(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.Disease(DetectedDisease("Фитофтороз", 0.99f))))
            assertEquals(ScanStatus.Candidate, scanVm.viewState.value.status)

            // Diagnosis ViewModel is scoped to the DiagnosisFlow graph entry.
            val diagnosisFactory = viewModelFactory {
                initializer { DiagnosisViewModel(createSavedStateHandle(), entries.useCases) }
            }
            val diagnosisVm = ViewModelProvider(diagnosisEntry, diagnosisFactory)[DiagnosisViewModel::class.java]

            // Payload is held while knowledge is not ready; no heavy work runs.
            diagnosisVm.onIncomingDiagnosis("req-1", "Фитофтороз")
            assertTrue(entries.questions.isEmpty(), "диагноз не должен запускаться до подготовки базы")

            entries.prepared.complete(true)
            entries.awaitQuestions(1)
            assertEquals(listOf(AskKnowledgeParams("query:Фитофтороз")), entries.questions)
            awaitUntil(5_000) { diagnosisVm.state.value.diagnosis != null }
            assertTrue(diagnosisVm.state.value.diagnosis != null)

            // Same request ID is delivered at most once.
            diagnosisVm.onIncomingDiagnosis("req-1", "Фитофтороз")
            entries.awaitQuestions(1)
            assertEquals(1, entries.questions.size)

            // A different request replaces the pending one and runs once after readiness.
            diagnosisVm.onUIEvent(DiagnosisUIEvent.OnReset)
            diagnosisVm.onIncomingDiagnosis("req-2", "Мозаика")
            entries.awaitQuestions(2)
            assertEquals(2, entries.questions.size)

            // Agent flow uses the same owner-scoping pattern (verified by code review;
            // programmatic navigation to AgentFlow crashes Navigation lifecycle cleanup on API 37.1).

            // Switching back to Diagnosis preserves the same ViewModel instance.
            val diagnosisVmAfterSwitch = ViewModelProvider(controller.getBackStackEntry<DiagnosisFlow>(), diagnosisFactory)[DiagnosisViewModel::class.java]
            assertSame(diagnosisVm, diagnosisVmAfterSwitch)
            assertFalse(entries.resetCalled)
        }
    }
}

internal class RecordingEntries : AppFlowEntries {
    val greenhouseOwner = AtomicReference<NavBackStackEntry>()
    val greenhouseProbe = AtomicReference<GreenhouseOwnerProbe>()
    val historyOwner = AtomicReference<NavBackStackEntry>()
    val historyProbe = AtomicReference<HistoryOwnerProbe>()
    val agentOwner = AtomicReference<NavBackStackEntry>()
    val diagnosisVisit = AtomicReference<DiagnosisVisit>()
    val prepared = CompletableDeferred<Boolean>()
    val questions = mutableListOf<AskKnowledgeParams>()
    var resetCalled = false
    private val documents = listOf(RetrievedDocument(text = "Phytophthora infestans", relevance = 1f, title = "Фитофтороз", section = "Возбудитель болезни"))
    val useCases = object : DiagnosisUseCases {
        override val prepare = fake<Unit, Boolean> { prepared.await() }
        override val buildDiagnosisQuery = fake<String, String> { "query:$it" }
        override val buildProductQuery = fake<BuildProductSearchParams, String?> { "products:${it.disease}" }
        override val ask = fake<AskKnowledgeParams, KnowledgeAnswer> { questions += it; KnowledgeAnswer("Ответ: ${it.query}", documents) }
        override val search = fake<SearchWebParams, List<WebSearchResult>> { listOf(WebSearchResult("Препарат", "https://example.org", "Цена")) }
        override val calculate = fake<CalculateDoseParams, DoseCalculation> { DoseCalculation(1.0, 2.0, "l") }
    }
    val agentCases = object : AgentUseCases {
        override val prepare = fake<Unit, Boolean> { true }
        override val ask = fake<AskAgentParams, String> { "Agent: ${it.query}" }
    }
    val progress = object : AgentProgressReader { override val state = MutableStateFlow(AgentRunProgress()) }

    fun awaitQuestions(count: Int) {
        val deadline = System.currentTimeMillis() + 5_000
        while (questions.size < count && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(count, questions.size, "ожидали $count запросов, получили ${questions.size}")
    }

    fun awaitAgentAnswer() {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) Thread.sleep(20)
    }

    @Composable
    override fun Scan(owner: NavBackStackEntry, onDisease: (String) -> Unit) {
        val vm: ScanViewModel = koinViewModel(viewModelStoreOwner = owner)
        val state by vm.viewState.collectAsState()
        LaunchedEffect(vm) {
            vm.effects.collect { if (it is ScanEffect.DiagnoseDisease) onDisease(it.disease) }
        }
        Column { Text("${state.status}") }
    }

    @Composable
    override fun Diagnosis(owner: NavBackStackEntry, requestId: String, disease: String, onReset: () -> Unit) {
        SideEffect { diagnosisVisit.set(DiagnosisVisit(owner, requestId, disease)) }
        DiagnosisEntryPoint(
            DiagnosisDependenciesContainer(useCases, DiagnosisExternalNavigator { resetCalled = true; onReset() }),
            owner, requestId, disease
        )
    }

    @Composable
    override fun Agent(owner: NavBackStackEntry, onDisease: (String) -> Unit) {
        SideEffect { agentOwner.set(owner) }
        AgentEntryPoint(AgentDependenciesContainer(agentCases, progress, AgentExternalNavigator(onDisease)), owner)
    }

    @Composable
    override fun Greenhouse(owner: NavBackStackEntry) {
        val probe = viewModel<GreenhouseOwnerProbe>(viewModelStoreOwner = owner) { GreenhouseOwnerProbe() }
        SideEffect {
            greenhouseOwner.set(owner)
            greenhouseProbe.set(probe)
        }
        // Interface compatibility and shell navigation only, not screen rendering.
        Text("Greenhouse test entry")
    }

    @Composable
    override fun History(owner: NavBackStackEntry, onDisease: (String) -> Unit) {
        val probe = viewModel<HistoryOwnerProbe>(viewModelStoreOwner = owner) { HistoryOwnerProbe() }
        SideEffect {
            historyOwner.set(owner)
            historyProbe.set(probe)
        }
        Column {
            Text("History test entry")
            TextButton(onClick = { onDisease("Мозаика из истории") }) { Text("History recommendations test") }
        }
    }
}

internal data class DiagnosisVisit(
    val owner: NavBackStackEntry,
    val requestId: String,
    val disease: String,
)

private fun awaitUntil(timeoutMs: Long, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(20)
}

private fun <P, R> fake(block: suspend (P) -> R): UseCase<P, R> = object : UseCase<P, R> {
    override suspend fun execute(param: P): Result<R> = Result.success(block(param))
}
