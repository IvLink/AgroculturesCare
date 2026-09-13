package link.agroculturescare

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Сквозная UI-регрессия «ОПРЕДЕЛИТЬ ничего не делает»: запускает установленный androidApp,
 * вводит русское название, нажимает кнопку, проверяет видимый прогресс и настоящий ответ.
 * Use case напрямую не вызывается — иначе ранний return в DiagnosisScreen не был бы замечен.
 *
 * Под @Probe: нужны androidApp и модели в ЕГО filesDir, прогон занимает десятки секунд.
 * Приложение перезапускается без очистки данных; тестовый APK свои модели не загружает.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class DiagnosisUiProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation

    @Test
    fun diagnoseButtonShowsProgressAndThenAnAnswer() {
        ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("am force-stop $APP_PACKAGE")
        ).use { it.readBytes() }
        instrumentation.targetContext.startActivity(
            Intent().setClassName(APP_PACKAGE, "$APP_PACKAGE.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )

        val input = awaitNode("поле болезни после подготовки базы", 120_000) {
            it.className == "android.widget.EditText" && it.isEnabled
        }
        assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_CLICK), "Не удалось сфокусировать поле болезни")
        shell("input text Phytophthora")
        shell("input keyevent KEYCODE_BACK")

        val buttonLabel = awaitNode("активная кнопка ОПРЕДЕЛИТЬ") {
            it.text?.toString() == "ОПРЕДЕЛИТЬ" && it.clickableParent()?.isEnabled == true
        }
        val button = checkNotNull(buttonLabel.clickableParent())
        val startedAt = SystemClock.elapsedRealtime()
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))

        val progress = awaitNode("видимый прогресс диагностики", 10_000) {
            it.text?.toString()?.startsWith("Ищу в справочнике и формирую ответ,") == true
        }
        println("[diagnosis-ui] прогресс через ${SystemClock.elapsedRealtime() - startedAt} мс: ${progress.text}")
        assertFalse(nodes().any { it.className == "android.widget.EditText" },
            "Во время диагностики не должно оставаться поля повторной отправки")

        val answer = awaitNode("ответ с мерами борьбы", 180_000) {
            it.text?.toString()?.contains("Меры борьбы") == true
        }
        println("[diagnosis-ui] ответ через ${SystemClock.elapsedRealtime() - startedAt} мс:\n${answer.text}")
        assertFalse(nodes().any {
            it.text?.toString()?.startsWith("Ищу в справочнике и формирую ответ,") == true
        }, "После ответа прогресс должен исчезнуть")
    }

    private fun awaitNode(
        description: String,
        timeoutMillis: Long = 5_000,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        do {
            val current = nodes()
            check(current.none { it.text?.toString() == "Не получилось" }) {
                "Ошибка приложения: ${current.mapNotNull { it.text }.joinToString(" | ")}"
            }
            current.firstOrNull(predicate)?.let { return it }
            SystemClock.sleep(200)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("Не появился $description. Экран: ${nodes().mapNotNull { it.text }.joinToString(" | ")}")
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        val root = automation.rootInActiveWindow ?: return emptyList()
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.packageName?.toString() != APP_PACKAGE) return
            result += node
            repeat(node.childCount) { index -> node.getChild(index)?.let(::visit) }
        }
        visit(root)
        return result
    }

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
    }

    private fun AccessibilityNodeInfo.clickableParent(): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = this
        while (current != null && !current.isClickable) current = current.parent
        return current
    }

    private companion object {
        const val APP_PACKAGE = "link.agroculturescare"
    }
}
