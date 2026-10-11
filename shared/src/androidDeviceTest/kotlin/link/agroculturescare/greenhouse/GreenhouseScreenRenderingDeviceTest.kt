package link.agroculturescare.greenhouse

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import link.agroculturescare.greenhouse.flow.GreenhouseUIError
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Real ViewModel/mapper/EntryPoint/screen with fixed telemetry, not domain integration.
 * Uses frame-bounded semantics observation/actions, not Espresso or injected touch events.
 */
class GreenhouseScreenRenderingDeviceTest {
    @Test
    fun realEntryPointRendersReadingsAndDispatchesSelectionAndErrorRecovery() {
        ActivityScenario.launch(GreenhouseScreenSmokeActivity::class.java).use { scenario ->
            awaitRendered(scenario, "28.4 °C", "Нет показания", "Не установлен")
            scenario.onActivity { activity ->
                val text = renderedText(activity)
                assertTrue("Участок" in text)
                assertTrue("Датчики · демонстрационный режим" in text)
                assertTrue("Актуально" in text)
                assertTrue("Устарело" in text)
                val state = activity.featureViewModel().state.value
                assertEquals(GreenhouseScenario.NORMAL, state.scenario)
                assertTrue(listOf("Температура воздуха", "Влажность воздуха", "Температура грунта", "Влажность почвы").all { it in text })
                assertNull(state.uiError)
                clickSemanticText(activity, "Влажность почвы")
                assertEquals(GreenhouseMetric.SOIL_MOISTURE, activity.featureViewModel().state.value.selectedMetric)
            }

            var previous: Any? = null
            scenario.onActivity { previous = it.featureViewModel() }
            scenario.recreate()
            awaitRendered(scenario, "28.4 °C")
            scenario.onActivity { activity ->
                assertSame(previous, activity.featureViewModel(), "Configuration recreation must retain the owner's ViewModelStore instance")
                assertEquals(GreenhouseMetric.SOIL_MOISTURE, activity.featureViewModel().state.value.selectedMetric, "Selection must survive Activity recreation")
                clickSemanticText(activity, "Нет связи")
            }

            awaitRendered(scenario, "Не удалось загрузить данные. Можно повторить или выбрать другой демо-сценарий.")
            scenario.onActivity { activity ->
                val state = activity.featureViewModel().state.value
                assertEquals(GreenhouseScenario.CONNECTION_ERROR, state.scenario)
                assertEquals(GreenhouseUIError.LOAD_FAILED, state.blockingError)
                assertNull(state.uiError)
                assertNull(state.data, "Do not relabel previous scenario data as connection-error data")
                clickSemanticText(activity, "Обычный день")
            }
            awaitRendered(scenario, "28.4 °C")
            scenario.onActivity { activity ->
                assertEquals(GreenhouseScenario.NORMAL, activity.featureViewModel().state.value.scenario)
                assertNull(activity.featureViewModel().state.value.uiError)
                assertNull(activity.featureViewModel().state.value.blockingError)
            }
        }
    }

    private fun renderedText(activity: GreenhouseScreenSmokeActivity): List<String> =
        activity.semanticNodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
        }

    private fun clickSemanticText(activity: GreenhouseScreenSmokeActivity, text: String) {
        val node = activity.semanticNodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.Text)?.any { annotated -> annotated.text == text } == true &&
                it.config.getOrNull(SemanticsActions.OnClick)?.action != null
        }
        requireNotNull(node) { "No clickable semantics node with text '$text': ${renderedText(activity)}" }
        assertTrue(requireNotNull(node.config.getOrNull(SemanticsActions.OnClick)?.action).invoke())
    }

    private fun awaitRendered(scenario: ActivityScenario<GreenhouseScreenSmokeActivity>, vararg expected: String) {
        val rendered = CompletableFuture<Unit>()
        val deadline = SystemClock.uptimeMillis() + 8_000
        scenario.onActivity { activity ->
            fun checkFrame() {
                if (rendered.isDone) return
                val text = renderedText(activity)
                // Header semantics appear only after EntryPoint has constructed its ViewModel.
                val state = if (text.isEmpty()) null else activity.featureViewModel().state.value
                if (state != null && !state.isLoading && expected.all { it in text }) {
                    rendered.complete(Unit)
                } else if (SystemClock.uptimeMillis() >= deadline) {
                    rendered.completeExceptionally(AssertionError("Expected ${expected.toList()}, rendered $text; state=$state"))
                } else {
                    activity.window.decorView.postOnAnimation { checkFrame() }
                }
            }
            activity.window.decorView.postOnAnimation { checkFrame() }
        }
        rendered.get(10, TimeUnit.SECONDS)
    }
}
