package link.agroculturescare.llm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import org.junit.Test
import org.junit.runner.RunWith

private const val QUESTION = "Ответь одним предложением по-русски: чем опасна фитофтора для томата?"

/**
 * Влезает ли Gemma 4 E4B в тестовое устройство ВООБЩЕ.
 *
 * План предписывает пробовать E4B после того, как MVP работает на E2B. Полный прогон
 * (StepFlowProbeTest -e model gemma-4-E4B-it.litertlm) на POCO F3 не доходит до ответа:
 * lowmemorykiller убивает процесс прямо на загрузке весов, и это не зависит от окна контекста —
 * замерено при 4096 и при 2048 токенов, обе CPU- и GPU-сборки:
 *
 *     E2B  (2.59 ГБ)      окно 4096  ->  пик PSS 1881 МБ, ответ за 39 с
 *     E4B  (3.66 ГБ)      окно 4096  ->  убит на пике 2688 МБ
 *     E4B  (3.66 ГБ)      окно 2048  ->  убит на пике 2786 МБ
 *     E4B-gpu (2.97 ГБ)   окно 4096  ->  убит на пике 2888 МБ
 *
 * Но в полном прогоне вместе с моделью в процессе живёт эмбеддер (118 МБ ONNX) и база. Эта проба
 * снимает всё лишнее и оставляет один вопрос: дело в самой модели или в соседях по процессу. Если
 * E4B грузится здесь — значит вопрос решается порядком загрузки (выгружать эмбеддер перед вызовом
 * модели), если нет — E4B на этом устройстве недоступна, и обсуждать нечего.
 *
 * ОТВЕТ (2026-09-08, POCO F3, 5.65 ГБ): недоступна. Одна модель, пустой процесс, ни эмбеддера, ни
 * базы — убита на пике PSS 2724 МБ, до первого токена дело не дошло. Соседи по процессу ни при чём:
 * столько памяти на этом устройстве просто нет — lowmemorykiller перед этим выносит всё подряд
 * (gms, клавиатуру, лаунчерные сервисы) и всё равно не набирает нужного, «direct reclaim and
 * thrashing (382%)». Остаёмся на E2B; пробу имеет смысл повторить на устройстве с 8+ ГБ.
 *
 * Утверждений нет намеренно: это разделительный эксперимент, его результат читают глазами.
 *
 * adb shell "am instrument -w -e class link.agroculturescare.llm.E4bFitProbeTest \
 *   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner"
 */
@Probe
@RunWith(AndroidJUnit4::class)
class E4bFitProbeTest {

    @Test
    fun loadsE4bWithNothingElseInTheProcess() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backend = llmBackendOf(LLM_BACKEND)

        println("========== E4B FIT PROBE ==========")
        for (weights in listOf("gemma-4-E4B-it.litertlm", "gemma-4-E4B-it-gpu.litertlm")) {
            if (!File(context.filesDir, weights).exists()) {
                println("[$weights] пропущено: файла нет на устройстве")
                continue
            }
            val startedAt = System.currentTimeMillis()
            val outcome = runCatching {
                GemmaEngine.fromFile(context, backend, weights).use { it.ask(QUESTION, maxOutputToken = 48) }
            }
            val seconds = (System.currentTimeMillis() - startedAt) / 1000
            println(
                "[$backend + $weights, $seconds с] " +
                    outcome.fold({ "ответ: ${it.take(200)}" }, { "ошибка: ${it.message?.take(200)}" })
            )
        }
        println("===================================")
    }
}
