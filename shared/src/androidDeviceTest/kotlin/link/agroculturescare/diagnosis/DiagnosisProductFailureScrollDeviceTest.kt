package link.agroculturescare.diagnosis

import android.content.Intent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import link.agroculturescare.Busy
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
import link.agroculturescare.domain.exception.WebSearchException
import link.agroculturescare.error.UIError
import link.agroculturescare.web.model.SearchWebParams
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.test.*

/** Executed by main on the phone; geometry evidence uses the real screen's semantics, not a duplicate layout. */
@RunWith(AndroidJUnit4::class)
class DiagnosisProductFailureScrollDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun internetFailureKeepsViewportAndActionAnchorAndRetryUsesSameRetainedInputs() = withScenario { fixture ->
        val before = startSearchAndAssertStableBusy(fixture)
        completeFailureAndAssertStable(fixture, 0, ErrorKeys.CONNECTION, null, before)
        assertLocalizedFeedback(CONNECTION_TITLE, CONNECTION_DESCRIPTION, SERVICE_TITLE)

        // Explicit user scroll, not application auto-scroll: reach the appended retry control.
        compose.onNodeWithText("Повторить").performScrollTo().performClick()
        compose.waitUntil(5_000) { fixture.requests.size == 2 }
        compose.runOnIdle {
            assertEquals(Busy.SearchingProducts, fixture.model.get().state.value.busy)
            assertEquals(fixture.diagnosis, fixture.model.get().state.value.diagnosis)
            assertEquals(List(2) { SearchWebParams(fixture.query) }, fixture.searchInputs.toList())
            assertEquals(List(2) { BuildProductSearchParams(fixture.disease, fixture.documents) }, fixture.productInputs.toList())
            assertEquals(emptyList(), fixture.forbiddenCalls.toList())
            fixture.requests[1].reply.complete(Result.failure(WebSearchException(ErrorKeys.CONNECTION)))
        }
        compose.waitUntil(5_000) { fixture.model.get().state.value.uiError?.key == ErrorKeys.CONNECTION && fixture.model.get().state.value.busy == null }
        compose.onNodeWithText("Скрыть").performScrollTo().performClick()
        assertDismissedPayload(fixture, expectedRequests = 2)
    }

    @Test
    fun serverFailureKeepsViewportAndActionAnchorWithDistinctUnderstandableFeedbackAndDismissal() = withScenario { fixture ->
        val before = startSearchAndAssertStableBusy(fixture)
        completeFailureAndAssertStable(fixture, 0, ErrorKeys.SERVICE, 503, before)
        assertLocalizedFeedback(SERVICE_TITLE, SERVICE_DESCRIPTION, CONNECTION_TITLE)
        compose.onNodeWithText("Скрыть").performScrollTo().performClick()
        assertDismissedPayload(fixture, expectedRequests = 1)
    }

    private fun startSearchAndAssertStableBusy(fixture: DiagnosisScrollFixture): Viewport {
        compose.waitUntil(5_000) { fixture.model.get() != null }
        compose.onNodeWithText(FIND_PRODUCTS).performScrollTo().assertIsDisplayed().assertIsEnabled()
        val before = viewport("before")
        assertTrue(before.scroll > 0f, "Long recommendations must actually be scrolled; a top-only fixture cannot catch this bug")
        compose.onNodeWithText(FIND_PRODUCTS).performClick()
        compose.waitUntil(5_000) { fixture.requests.size == 1 }
        compose.onNodeWithText(FIND_PRODUCTS).assertIsNotEnabled()
        compose.onNodeWithText("НАЧАТЬ ЗАНОВО").assertIsNotEnabled()
        assertEquals(before, viewport("busy"), "Starting product search must not unmount actions or jump the viewport")
        compose.runOnIdle {
            assertEquals(Busy.SearchingProducts, fixture.model.get().state.value.busy)
            assertEquals(fixture.diagnosis, fixture.model.get().state.value.diagnosis)
            assertEquals(listOf(SearchWebParams(fixture.query)), fixture.searchInputs.toList())
            assertEquals(listOf(BuildProductSearchParams(fixture.disease, fixture.documents)), fixture.productInputs.toList())
        }
        return before
    }

    private fun completeFailureAndAssertStable(fixture: DiagnosisScrollFixture, request: Int, key: String, status: Int?, before: Viewport) {
        compose.runOnIdle {
            fixture.requests[request].reply.complete(Result.failure(WebSearchException(key,
                IllegalStateException("https://private.test?key=qa-diagnostic-secret"), status)))
        }
        compose.waitUntil(5_000) { fixture.model.get().state.value.uiError?.key == key && fixture.model.get().state.value.busy == null }
        compose.onNodeWithText(FIND_PRODUCTS).assertIsDisplayed().assertIsEnabled()
        assertEquals(before, viewport("failed:$key"), "Appending error feedback must not move recommendations or the clicked action")
        compose.runOnIdle {
            val state = fixture.model.get().state.value
            assertEquals(UIError.Warning("", id = status?.toString(), key = key), state.uiError)
            assertEquals(fixture.diagnosis, state.diagnosis)
            assertEquals(fixture.disease, state.disease)
            assertEquals(emptyList(), state.offers)
            assertNull(state.noProducts, "Network/server failures are not a successful no-products result")
            assertTrue(state.canRetryError)
            assertEquals(emptyList(), fixture.forbiddenCalls.toList())
        }
        compose.onNodeWithText("qa-diagnostic-secret", substring = true).assertDoesNotExist()
    }

    private fun assertLocalizedFeedback(title: String, description: String, wrongTitle: String) {
        compose.onNodeWithText(wrongTitle).assertDoesNotExist()
        // Only now deliberately scroll to the appended feedback to inspect the user's visible copy.
        compose.onNodeWithText(description).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(title).assertIsDisplayed()
        assertNotEquals(title, description)
    }

    private fun assertDismissedPayload(fixture: DiagnosisScrollFixture, expectedRequests: Int) {
        compose.runOnIdle {
            val state = fixture.model.get().state.value
            assertNull(state.uiError)
            assertFalse(state.canRetryError)
            assertEquals(fixture.diagnosis, state.diagnosis)
            assertEquals(fixture.disease, state.disease)
            assertEquals(expectedRequests, fixture.requests.size)
            assertEquals(emptyList(), fixture.forbiddenCalls.toList())
        }
        compose.onNodeWithText(CONNECTION_TITLE).assertDoesNotExist()
        compose.onNodeWithText(SERVICE_TITLE).assertDoesNotExist()
    }

    private fun viewport(phase: String): Viewport {
        // Fetch outside runOnIdle: Compose test synchronization cannot be called from the UI thread.
        val node = compose.onNodeWithTag("recommendations-scroll", useUnmergedTree = true).fetchSemanticsNode()
        val bounds = compose.onNodeWithText(FIND_PRODUCTS).fetchSemanticsNode().boundsInRoot
        val scroll = compose.runOnIdle { node.config[SemanticsProperties.VerticalScrollAxisRange].value() }
        val result = Viewport(scroll, bounds)
        println("[diagnosis-scroll] phase=$phase scroll=${result.scroll} findProductsBounds=${result.actionBounds}")
        return result
    }

    private fun withScenario(block: (DiagnosisScrollFixture) -> Unit) {
        val originalGlobal = GlobalContext.getOrNull()
        val fixture = DiagnosisScrollFixture()
        DiagnosisScrollTestSession.fixture = fixture
        val context = InstrumentationRegistry.getInstrumentation().context
        try {
            ActivityScenario.launch<DiagnosisScrollTestActivity>(Intent(context, DiagnosisScrollTestActivity::class.java)).use {
                block(fixture)
            } // Activity's own ViewModelStore clears the real ViewModel and its snapshot collection.
        } finally {
            fixture.releaseReplies()
            DiagnosisScrollTestSession.fixture = null
            assertSame(originalGlobal, GlobalContext.getOrNull(), "Fixture must not replace or stop the app's global graph")
        }
    }

    private data class Viewport(val scroll: Float, val actionBounds: Rect)

    private companion object {
        const val FIND_PRODUCTS = "НАЙТИ ПРЕПАРАТЫ"
        const val CONNECTION_TITLE = "Ошибка подключения"
        const val CONNECTION_DESCRIPTION = "Не удалось связаться с сервисом поиска. Проверьте подключение к интернету и повторите поиск."
        const val SERVICE_TITLE = "Ошибка сервиса поиска"
        const val SERVICE_DESCRIPTION = "Сервис поиска временно недоступен. Рекомендации остаются доступны. Повторите поиск позже."
    }
}
