package link.agroculturescare.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import link.agroculturescare.AgentUiState
import link.agroculturescare.AppStrings
import link.agroculturescare.agent.flow.AgentViewModel
import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.rag.model.AskKnowledgeParams
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Real shell and entry-point actions with fake use cases; never starts Gemma or downloads models.
 * Like GreenhouseTabNavigationDeviceTest, requires a working Espresso environment.
 */
class AgroSearchNavigationDeviceTest {
    private val entries = RecordingEntries().also {
        it.prepared.complete(true)
        NavigationTestSession.entries = it
        NavigationTestSession.controller = AtomicReference()
        NavigationTestSession.ready = CountDownLatch(1)
    }

    @get:Rule
    val compose = createAndroidComposeRule<NavigationTestActivity>()

    @Test
    fun closeSearchReturnsToOriginalGreenhouseEntryWithItsStoreAndSelection() {
        openGreenhouse()
        val originalOwner = compose.runOnIdle { entries.greenhouseOwner.get() }
        val originalProbe = compose.runOnIdle { entries.greenhouseProbe.get() }
        val originalStore = compose.runOnIdle {
            originalProbe.selection = "humidity selected before search"
            originalOwner.viewModelStore
        }

        openSearch()
        assertBottomTabsAbsent()
        compose.runOnIdle {
            // Search is pushed, not a tab switch that saves and recreates the source entry.
            assertSame(originalOwner, controller.getBackStackEntry<GreenhouseFlow>())
            assertSame(originalStore, originalOwner.viewModelStore)
            assertNotSame(originalStore, entries.agentOwner.get().viewModelStore)
        }

        compose.onNodeWithContentDescription("Закрыть агропоиск").performClick()
        compose.onNodeWithText("Greenhouse test entry").assertIsDisplayed()
        compose.onNodeWithText("Участок").assertIsSelected()
        assertBottomTabsVisible()
        compose.runOnIdle {
            assertTrue(controller.currentBackStackEntry!!.destination.hasRoute<GreenhouseDestination>())
            assertSame(originalOwner, entries.greenhouseOwner.get())
            assertSame(originalStore, entries.greenhouseOwner.get().viewModelStore)
            assertSame(originalProbe, entries.greenhouseProbe.get())
            assertEquals("humidity selected before search", entries.greenhouseProbe.get().selection)
        }
    }

    @Test
    fun diseaseSelectionUsesAgentOwnedRecommendationsAndBackReturnsToSearch() {
        openGreenhouse()
        val agentVm = openSearch()
        val agentOwner = compose.runOnIdle { entries.agentOwner.get() }
        val agentStore = compose.runOnIdle { agentOwner.viewModelStore }
        assertBottomTabsAbsent()

        selectDisease("Фитофтороз")
        val visit = assertRecommendations("Фитофтороз")
        compose.runOnIdle {
            assertSame(agentOwner, visit.owner)
            assertSame(agentStore, visit.owner.viewModelStore)
            assertNotSame(controller.getBackStackEntry<DiagnosisFlow>().viewModelStore, visit.owner.viewModelStore)
            assertNotSame(compose.activity.viewModelStore, visit.owner.viewModelStore)
            val diagnosisVm = ViewModelProvider(visit.owner)[DiagnosisViewModel::class.java]
            assertEquals("Фитофтороз", diagnosisVm.state.value.disease)
            assertEquals(listOf(AskKnowledgeParams("query:Фитофтороз")), entries.questions.toList())
        }

        // Exercise the activity's back dispatcher, not a direct test-only navigation callback.
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertSearchVisible()
        compose.runOnIdle {
            assertSame(agentOwner, entries.agentOwner.get())
            assertSame(agentStore, entries.agentOwner.get().viewModelStore)
            assertSame(agentVm, ViewModelProvider(entries.agentOwner.get())[AgentViewModel::class.java])
            assertFalse(entries.resetCalled, "Back must not invoke the diagnosis reset action")
        }
        compose.onNodeWithContentDescription("Закрыть агропоиск").performClick()
        compose.onNodeWithText("Участок").assertIsSelected()
        compose.onNodeWithText("Greenhouse test entry").assertIsDisplayed()
    }

    @Test
    fun recommendationsResetReturnsToSearchAndNextDiseaseGetsANewRequest() {
        openGreenhouse()
        val agentVm = openSearch()
        selectDisease("Фитофтороз")
        val firstVisit = assertRecommendations("Фитофтороз")

        compose.onNodeWithText(AppStrings.diagnosisRestart).performScrollTo().performClick()
        assertSearchVisible()
        compose.runOnIdle {
            assertTrue(entries.resetCalled)
            assertSame(firstVisit.owner, entries.agentOwner.get())
            assertSame(agentVm, ViewModelProvider(entries.agentOwner.get())[AgentViewModel::class.java])
            val diagnosisVm = ViewModelProvider(firstVisit.owner)[DiagnosisViewModel::class.java]
            assertEquals(null, diagnosisVm.state.value.diagnosis)
        }

        selectDisease("Мозаика")
        val secondVisit = assertRecommendations("Мозаика")
        compose.runOnIdle {
            assertSame(firstVisit.owner, secondVisit.owner)
            assertNotEquals(firstVisit.requestId, secondVisit.requestId)
            assertEquals(
                listOf(AskKnowledgeParams("query:Фитофтороз"), AskKnowledgeParams("query:Мозаика")),
                entries.questions.toList(),
            )
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertSearchVisible()
    }

    private val controller get() = NavigationTestSession.controller.get()

    private fun openGreenhouse() {
        compose.onNodeWithText("Участок").performClick().assertIsSelected()
        compose.onNodeWithText("Greenhouse test entry").assertIsDisplayed()
    }

    private fun openSearch(): AgentViewModel {
        compose.onNodeWithContentDescription("Агропоиск").performClick()
        compose.waitUntil(5_000) { entries.agentOwner.get() != null }
        val vm = compose.runOnIdle { ViewModelProvider(entries.agentOwner.get())[AgentViewModel::class.java] }
        compose.waitUntil(5_000) { vm.state.value == AgentUiState.Idle }
        assertSearchVisible()
        return vm
    }

    private fun assertSearchVisible() {
        compose.onNodeWithText("Агропоиск").assertIsDisplayed()
        // Returning from recommendations can restore the search form's scroll position.
        compose.onNodeWithText("Поиск по болезни").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть агропоиск").assertIsDisplayed()
        assertBottomTabsAbsent()
        compose.runOnIdle {
            assertTrue(controller.currentBackStackEntry!!.destination.hasRoute<AgentDestination>())
        }
    }

    private fun selectDisease(disease: String) {
        compose.onNodeWithText("Название болезни").performScrollTo().performTextReplacement(disease)
        compose.onNodeWithText("Найти рекомендации").performScrollTo().performClick()
    }

    private fun assertRecommendations(disease: String): DiagnosisVisit {
        compose.waitUntil(5_000) {
            compose.runOnIdle {
                entries.diagnosisVisit.get()?.takeIf { it.disease == disease }?.let {
                    ViewModelProvider(it.owner)[DiagnosisViewModel::class.java].state.value.diagnosis != null
                } == true
            }
        }
        compose.onNodeWithText("Рекомендации").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").assertIsDisplayed()
        compose.onNodeWithText(disease).performScrollTo().assertIsDisplayed()
        assertBottomTabsAbsent()
        return compose.runOnIdle {
            val entry = controller.currentBackStackEntry!!
            assertTrue(entry.destination.hasRoute<AgentRecommendationsDestination>())
            val route = entry.toRoute<AgentRecommendationsDestination>()
            val visit = entries.diagnosisVisit.get()
            assertTrue(visit.owner.destination.hasRoute<AgentFlow>())
            assertTrue(route.requestId.isNotBlank())
            assertEquals(disease, route.disease)
            assertEquals(route.requestId, visit.requestId)
            assertEquals(route.disease, visit.disease)
            visit
        }
    }

    // User-facing shell labels only: no dependency on the History entry implementation.
    private val bottomTabLabels = listOf("Камера", "История", "Участок")

    private fun assertBottomTabsAbsent() {
        bottomTabLabels.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    private fun assertBottomTabsVisible() {
        bottomTabLabels.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
    }
}
