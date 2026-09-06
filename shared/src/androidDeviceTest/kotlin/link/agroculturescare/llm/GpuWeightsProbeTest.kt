package link.agroculturescare.llm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import link.agroculturescare.Probe
import org.junit.Test
import org.junit.runner.RunWith

private const val QUESTION = "Ответь одним предложением по-русски: чем опасна фитофтора для томата?"

/**
 * Разделяет две причины, которые иначе сливаются в одну.
 *
 * На POCO F3 GPU-бэкенд работает и считает быстрее CPU, но выдаёт мусор — вперемешку деванагари,
 * иероглифные скобки и обрывки слов (`<удаफ्राЦена/>`). Вопрос: виноваты веса GPU-сборки
 * (`gemma-4-E2B-it-gpu.litertlm`) или сам путь исполнения на Adreno?
 *
 * Проба гоняет один и тот же вопрос тремя парами «бэкенд + файл весов». Решает всё третья:
 * если на CPU-весах GPU выдаёт связный текст — дело в сборке, если тот же мусор — в исполнении.
 *
 * Ответ получен 2026-09-06 на POCO F3: связный. Поэтому GemmaEngine грузит CPU-сборку на обоих
 * бэкендах, а `-gpu` файл не используется вовсе. Проба остаётся, чтобы перепроверить это на
 * другом устройстве или на следующей версии сборки.
 *
 * Утверждений нет намеренно: это разделительный эксперимент, его результат читают глазами.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class GpuWeightsProbeTest {

    @Test
    fun comparesBackendAndWeightsSeparately() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cpuWeights = "gemma-4-E2B-it.litertlm"
        val gpuWeights = "gemma-4-E2B-it-gpu.litertlm"

        println("========== GPU WEIGHTS PROBE ==========")
        for ((backend, weights) in listOf(
            LlmBackend.CPU to cpuWeights,
            LlmBackend.GPU to gpuWeights,
            LlmBackend.GPU to cpuWeights
        )) {
            if (!File(context.filesDir, weights).exists()) {
                println("[$backend + $weights] пропущено: файла нет на устройстве")
                continue
            }
            val outcome = runCatching {
                GemmaEngine.fromFile(context, backend, weights).use { it.ask(QUESTION, maxOutputToken = 48) }
            }
            println(
                "[$backend + $weights] " +
                    outcome.fold({ "ответ: ${it.take(160)}" }, { "ошибка: ${it.message?.take(160)}" })
            )
        }
        println("=======================================")
    }
}
