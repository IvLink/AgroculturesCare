package link.agroculturescare.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import link.agroculturescare.AppStrings
import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.rag.model.AskKnowledgeParams
import org.junit.Rule
import org.junit.Test
import kotlin.test.*

/** Shell ownership/back-stack regression with fake entries and fake knowledge use cases. */
class HistoryRecommendationsNavigationDeviceTest {
    private val entries = RecordingEntries().also {
        it.prepared.complete(true)
        NavigationTestSession.entries = it
        NavigationTestSession.controller = AtomicReference()
        NavigationTestSession.ready = CountDownLatch(1)
    }
    @get:Rule val compose = createAndroidComposeRule<NavigationTestActivity>()

    @Test
    fun historyRecommendationsUseHistoryFlowOwnerAndSystemBackRestoresItsEntryStoreAndSelection() {
        openHistory()
        val owner = compose.runOnIdle { entries.historyOwner.get() }
        val probe = compose.runOnIdle { entries.historyProbe.get() }
        val store = compose.runOnIdle {
            probe.selection = "today candidates before recommendations"
            owner.viewModelStore
        }
        openRecommendations()
        val visit = assertRecommendations()
        compose.runOnIdle {
            assertSame(owner, visit.owner)
            assertSame(store, visit.owner.viewModelStore)
            assertNotSame(compose.activity.viewModelStore, store)
            assertNotSame(controller.getBackStackEntry<DiagnosisFlow>().viewModelStore, store)
            assertEquals("Мозаика из истории", ViewModelProvider(visit.owner)[DiagnosisViewModel::class.java].state.value.disease)
            assertEquals(listOf(AskKnowledgeParams("query:Мозаика из истории")), entries.questions.toList())
        }
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertHistoryVisible()
        compose.runOnIdle {
            assertSame(owner, entries.historyOwner.get())
            assertSame(store, entries.historyOwner.get().viewModelStore)
            assertSame(probe, entries.historyProbe.get())
            assertEquals("today candidates before recommendations", entries.historyProbe.get().selection)
            assertFalse(entries.resetCalled)
        }
    }

    @Test
    fun historyRecommendationsResetReturnsToHistoryAndToolbarBackAlsoRestoresItsOwner() {
        openHistory()
        val owner = compose.runOnIdle { entries.historyOwner.get() }
        val store = compose.runOnIdle { owner.viewModelStore }
        openRecommendations()
        val first = assertRecommendations()
        compose.onNodeWithText(AppStrings.diagnosisRestart).performScrollTo().performClick()
        assertHistoryVisible()
        compose.runOnIdle {
            assertTrue(entries.resetCalled)
            assertSame(owner, entries.historyOwner.get())
            assertSame(store, entries.historyOwner.get().viewModelStore)
            assertNull(ViewModelProvider(owner)[DiagnosisViewModel::class.java].state.value.diagnosis)
        }
        openRecommendations()
        val second = assertRecommendations()
        compose.runOnIdle {
            assertSame(owner, second.owner)
            assertNotEquals(first.requestId, second.requestId)
            assertEquals(List(2) { AskKnowledgeParams("query:Мозаика из истории") }, entries.questions.toList())
        }
        compose.onNodeWithContentDescription("Назад").performClick()
        assertHistoryVisible()
        compose.runOnIdle { assertSame(owner, entries.historyOwner.get()) }
    }

    private val controller get() = NavigationTestSession.controller.get()
    private fun openHistory() {
        compose.onNodeWithText("История").performClick().assertIsSelected()
        assertHistoryVisible()
    }
    private fun assertHistoryVisible() {
        compose.onNodeWithText("History test entry").assertIsDisplayed()
        compose.onNodeWithText("История").assertIsSelected()
        listOf("Камера", "История", "Участок").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.runOnIdle { assertTrue(controller.currentBackStackEntry!!.destination.hasRoute<HistoryDestination>()) }
    }
    private fun openRecommendations() {
        compose.onNodeWithText("History recommendations test").performClick()
    }
    private fun assertRecommendations(): DiagnosisVisit {
        compose.waitUntil(5_000) {
            compose.runOnIdle {
                entries.diagnosisVisit.get()?.let { visit ->
                    visit.owner.destination.hasRoute<HistoryFlow>() &&
                        ViewModelProvider(visit.owner)[DiagnosisViewModel::class.java].state.value.diagnosis != null
                } == true
            }
        }
        compose.onNodeWithText("Рекомендации").assertIsDisplayed()
        compose.onNodeWithContentDescription("Назад").assertIsDisplayed()
        compose.onNodeWithText("Мозаика из истории").performScrollTo().assertIsDisplayed()
        listOf("Камера", "История", "Участок").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        return compose.runOnIdle {
            val destination = controller.currentBackStackEntry!!
            assertTrue(destination.destination.hasRoute<HistoryRecommendationsDestination>())
            val route = destination.toRoute<HistoryRecommendationsDestination>()
            val visit = entries.diagnosisVisit.get()
            assertTrue(route.requestId.isNotBlank())
            assertEquals("Мозаика из истории", route.disease)
            assertEquals(route.requestId, visit.requestId)
            assertEquals(route.disease, visit.disease)
            assertSame(controller.getBackStackEntry<HistoryFlow>(), visit.owner)
            visit
        }
    }
}
