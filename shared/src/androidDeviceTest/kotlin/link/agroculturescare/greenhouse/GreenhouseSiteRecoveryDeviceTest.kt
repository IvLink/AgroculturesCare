package link.agroculturescare.greenhouse

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.SensorStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.test.*

@RunWith(AndroidJUnit4::class)
class GreenhouseSiteRecoveryDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun lostConnectionShowsPreviousRealTimesWithoutDemoFallbackAndOnlySuccessfulRecoveryRestoresCurrent() = verifyRecovery(ErrorKeys.CONNECTION)

    @Test
    fun serverOutageShowsPreviousRealTimesWithoutDemoFallbackAndOnlySuccessfulRecoveryRestoresCurrent() = verifyRecovery(ErrorKeys.SERVICE)

    private fun verifyRecovery(errorKey: String) = withScenario { fixture, scenario ->
        compose.waitUntil(5_000) { fixture.requests.size == 1 }
        scenario.onActivity { fixture.model.set(it.featureViewModel()) }
        compose.runOnIdle {
            assertEquals(MeasurementOrigin.SIMULATOR, fixture.model.get().state.value.measurementOrigin)
            assertNull(fixture.model.get().state.value.data)
            fixture.requests[0].reply.complete(Result.success(fixture.initial))
        }
        awaitIdle(fixture)
        scrollTo(SIMULATOR_HEADER)
        compose.onNodeWithText("Зона: QA участок").assertIsDisplayed()
        compose.onNodeWithText("Источник: QA симулятор").assertIsDisplayed()
        assertNoLocalDemoControls()
        scrollTo("35.1 °C")
        compose.onAllNodesWithText("Актуально").assertCountEquals(4)
        compose.onAllNodesWithText("Замер: 11.10 12:00").assertCountEquals(4)
        compose.onNodeWithText("Предыдущие замеры").assertDoesNotExist()
        assertNoLocalDemoControls()
        val original = compose.runOnIdle { assertNotNull(fixture.model.get().state.value.data) }

        refreshFromHeader()
        compose.waitUntil(5_000) { fixture.requests.size == 2 }
        compose.runOnIdle {
            assertEquals(original, fixture.model.get().state.value.data, "A pending refresh alone does not change actual sample quality or times")
            fixture.requests[1].reply.complete(Result.failure(BusinessException.BlockingException(null, key = errorKey)))
        }
        awaitIdle(fixture)
        scrollTo("Предыдущие замеры")
        compose.onNodeWithText("Предыдущие замеры").assertIsDisplayed()
        compose.onNodeWithText(PREVIOUS_HINT).assertIsDisplayed()
        scrollTo("35.1 °C")
        compose.onAllNodesWithText("Актуально").assertCountEquals(0)
        compose.onAllNodesWithText("Предыдущий замер").assertCountEquals(4)
        compose.onAllNodesWithText("Замер: 11.10 12:00").assertCountEquals(4)
        compose.runOnIdle {
            val retained = assertNotNull(fixture.model.get().state.value.data)
            assertTrue(retained.isPreviousMeasurement)
            assertEquals(original.readings.map { it.value }, retained.readings.map { it.value })
            assertEquals(original.readings.map { it.measuredAt }, retained.readings.map { it.measuredAt })
            assertEquals(original.history, retained.history)
            assertEquals(original.zoneName, retained.zoneName)
            assertEquals(original.deviceName, retained.deviceName)
            assertEquals(MeasurementOrigin.SIMULATOR, retained.measurementOrigin)
            assertEquals(emptyList(), retained.events)
            assertTrue(retained.readings.all { it.status == SensorStatus.STALE })
            assertNull(fixture.model.get().state.value.blockingError)
        }
        assertNoLocalDemoControls()
        // Check the actual history section, not just simulator text in the source/device header.
        scrollTo(SIMULATOR_HISTORY)
        compose.onNodeWithText(PREVIOUS_HISTORY_HINT).assertIsDisplayed()
        compose.onNodeWithText("История за 24 часа · демо").assertDoesNotExist()
        scrollTo(PREVIOUS_EVENTS_HINT)
        compose.onNodeWithText("По актуальным показаниям событий нет.").assertDoesNotExist()

        refreshFromHeader()
        compose.waitUntil(5_000) { fixture.requests.size == 3 }
        scrollTo("35.1 °C")
        compose.onAllNodesWithText("Актуально").assertCountEquals(0)
        compose.onAllNodesWithText("Предыдущий замер").assertCountEquals(4)
        compose.onAllNodesWithText("Замер: 11.10 12:00").assertCountEquals(4)
        compose.runOnIdle {
            val previous = assertNotNull(fixture.model.get().state.value.data)
            assertTrue(previous.isPreviousMeasurement)
            assertEquals(original.readings.map { it.measuredAt }, previous.readings.map { it.measuredAt })
            assertTrue(previous.readings.all { it.status == SensorStatus.STALE }, "Pending retry must not claim these old values are current")
            fixture.requests[2].reply.complete(Result.success(fixture.recovered))
        }
        awaitIdle(fixture)
        scrollTo("25.2 °C")
        compose.onAllNodesWithText("Актуально").assertCountEquals(4)
        compose.onAllNodesWithText("Замер: 11.10 12:05").assertCountEquals(4)
        compose.onAllNodesWithText("Замер: 11.10 12:00").assertCountEquals(0)
        compose.onAllNodesWithText("Предыдущий замер").assertCountEquals(0)
        compose.onNodeWithText("Предыдущие замеры").assertDoesNotExist()
        assertNoLocalDemoControls()
        compose.runOnIdle {
            val recovered = assertNotNull(fixture.model.get().state.value.data)
            assertFalse(recovered.isPreviousMeasurement)
            assertEquals("25.2", recovered.readings.first().value)
            assertEquals("11.10 12:05", recovered.readings.first().measuredAt)
            assertEquals(3, recovered.history.size)
            assertNull(fixture.model.get().state.value.uiError)
            assertEquals(List(3) { GreenhouseScenario.NORMAL }, fixture.requests.map { it.scenario })
            assertEquals(emptyList(), fixture.forbiddenCalls.toList())
        }
    }

    private fun assertNoLocalDemoControls() {
        listOf("Датчики · демонстрационный режим", "Сценарий для проверки", "Обычный день", "Жарко и сухо").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
    }

    private fun scrollTo(text: String) {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText(text))
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun refreshFromHeader() {
        // The warning also has a refresh action. Select the topmost placed button instead
        // of an off-screen lazy-list node retained by prefetch after scrolling to history.
        val actions = compose.onAllNodesWithText("Обновить")
        val nodes = actions.fetchSemanticsNodes()
        val header = nodes.indices.filter { nodes[it].boundsInRoot.height > 0f }
            .minByOrNull { nodes[it].boundsInRoot.top }
        actions[assertNotNull(header, "Persistent refresh header must be present")].assertIsDisplayed().assertIsEnabled().performClick()
    }

    private fun awaitIdle(fixture: GreenhouseSiteFixture) {
        compose.waitUntil(5_000) { !fixture.model.get().state.value.isLoading }
    }

    private fun withScenario(block: (GreenhouseSiteFixture, ActivityScenario<GreenhouseSiteRecoveryTestActivity>) -> Unit) {
        val originalGlobal = GlobalContext.getOrNull()
        val fixture = GreenhouseSiteFixture()
        GreenhouseSiteTestSession.fixture = fixture
        val context = InstrumentationRegistry.getInstrumentation().context
        try {
            assertSame(originalGlobal, GlobalContext.getOrNull(), "Creating the isolated fixture must not register global Koin")
            ActivityScenario.launch<GreenhouseSiteRecoveryTestActivity>(Intent(context, GreenhouseSiteRecoveryTestActivity::class.java)).use {
                block(fixture, it)
            }
        } finally {
            fixture.dispose()
            GreenhouseSiteTestSession.fixture = null
            assertSame(originalGlobal, GlobalContext.getOrNull(), "Site fixture must never mutate the global app graph")
        }
    }

    private companion object {
        const val SIMULATOR_HEADER = "Датчики · сервер-симулятор на ПК"
        const val SIMULATOR_HISTORY = "История за 24 часа · сервер-симулятор"
        const val PREVIOUS_HINT = "Свежие показания не получены. Сохранены значения и время последнего успешного измерения; это не актуальные данные."
        const val PREVIOUS_HISTORY_HINT = "Показана ранее полученная история датчиков. Новые замеры с сервера не получены."
        const val PREVIOUS_EVENTS_HINT = "Без свежих замеров события не пересчитываются."
    }
}
