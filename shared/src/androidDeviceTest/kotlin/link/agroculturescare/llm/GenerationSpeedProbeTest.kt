package link.agroculturescare.llm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import link.agroculturescare.agent.di.AGENT_SYSTEM_PROMPT
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Замер, а не тест: сколько токенов в секунду реально выдаёт Gemma 4 E2B на этом устройстве и
 * соблюдается ли потолок [MAX_OUTPUT_TOKENS].
 *
 * Нужен, потому что на eval-прогоне один вызов дважды не уложился во внутренний 10-минутный
 * дедлайн сессии LiteRT-LM, и без цифры непонятно, что чинить: потолок генерации, скорость или
 * вырожденные повторы при жадном декодировании (см. docs/function-calling.md).
 *
 * Печатает: длину ответа, число токенов в сессии и время. Если ответ упёрся ровно в потолок —
 * значит потолок работает; если ушёл дальше — значит не применяется.
 */
@RunWith(AndroidJUnit4::class)
class GenerationSpeedProbeTest {

    @Test
    fun measuresGenerationSpeedAndOutputCap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = GemmaEngine.fromFile(context)

        println("========== GENERATION PROBE ==========")

        // Короткий ответ: базовая стоимость вызова (префилл + чуть-чуть генерации).
        val shortStart = System.currentTimeMillis()
        val shortAnswer = engine.ask("Ответь ровно одним словом: привет", maxOutputToken = 16)
        val shortMs = System.currentTimeMillis() - shortStart
        println("[потолок 16] ${shortMs}мс, символов: ${shortAnswer.length}, токенов в сессии: ${engine.tokenCount()}")
        println("[потолок 16] ответ: ${shortAnswer.take(200)}")

        /*
         * Заведомо «болтливый» запрос с маленьким потолком: если потолок применяется, вызов
         * закончится быстро и ответ будет обрезан. Отсюда же берём скорость генерации, не рискуя
         * упереться в 10-минутный дедлайн сессии.
         */
        /*
         * Прогрев, результат выбрасывается. Без него первый длинный вызов включает разовые
         * затраты (аллокации, прогрев кеша весов), и он оказывается ДОЛЬШЕ следующего с бо́льшим
         * потолком — на телефоне это дало отрицательную «скорость генерации». Замер обязан
         * сравнивать два одинаково прогретых вызова.
         */
        engine.resetSession()
        engine.ask("Перечисли три сорта томата.", maxOutputToken = 32)

        engine.resetSession()
        val cappedStart = System.currentTimeMillis()
        val cappedAnswer = engine.ask(
            "Напиши максимально подробный длинный текст про выращивание томатов: " +
                "сорта, почва, полив, подкормки, болезни, сбор урожая.",
            maxOutputToken = 64
        )
        val cappedMs = System.currentTimeMillis() - cappedStart
        val cappedTokens = engine.tokenCount()
        println("[потолок 64] ${cappedMs}мс, символов: ${cappedAnswer.length}, токенов в сессии: $cappedTokens")
        println("[потолок 64] хвост: ...${cappedAnswer.takeLast(120)}")

        engine.resetSession()
        val biggerStart = System.currentTimeMillis()
        val biggerAnswer = engine.ask(
            "Напиши максимально подробный длинный текст про выращивание томатов: " +
                "сорта, почва, полив, подкормки, болезни, сбор урожая.",
            maxOutputToken = 192
        )
        val biggerMs = System.currentTimeMillis() - biggerStart
        val biggerTokens = engine.tokenCount()
        println("[потолок 192] ${biggerMs}мс, символов: ${biggerAnswer.length}, токенов в сессии: $biggerTokens")

        /*
         * Разница между двумя потолками — это чистая генерация без префилла: промпт одинаковый,
         * поэтому его стоимость и его токены сокращаются. Сколько токенов реально сгенерировано,
         * берём из счётчика сессии, а не из потолка: модель может остановиться раньше сама, и
         * тогда деление на потолок дало бы завышенную скорость.
         */
        val extraTokens = biggerTokens - cappedTokens
        val extraMs = biggerMs - cappedMs
        if (extraTokens <= 0 || extraMs <= 0) {
            println(
                "[скорость] замер недействителен: разница ${extraTokens} токенов за ${extraMs}мс. " +
                    "Прогон с бо́льшим потолком обязан быть длиннее и дать больше токенов; если это " +
                    "не так, значит вмешался прогрев, троттлинг или ранняя остановка генерации."
            )
        } else {
            val perToken = extraMs / extraTokens.toDouble()
            println(
                "[скорость] $extraTokens токенов за ${extraMs}мс => " +
                    "~${"%.0f".format(perToken)} мс/токен, ${"%.2f".format(1000 / perToken)} токенов/с"
            )
            println("[оценка] 512 токенов ≈ ${"%.1f".format(512 * perToken / 60000)} мин генерации")
        }
        println("======================================")

        val longAnswer = biggerAnswer

        assertTrue(shortAnswer.isNotBlank(), "Ожидали непустой короткий ответ")
        assertTrue(longAnswer.isNotBlank(), "Ожидали непустой длинный ответ")

        /*
         * Стоимость префилла: тот же короткий вопрос, но с промптом размера агентского
         * (системный промпт + инструкции по инструментам). Если время резко вырастет при том же
         * потолке генерации — значит дорогой именно префилл, а не генерация.
         */
        engine.resetSession()
        val bigPrompt = buildString {
            append(AGENT_SYSTEM_PROMPT)
            append("\n\n")
            repeat(3) { index ->
                append(
                    "- инструмент$index: подробное описание инструмента с параметрами, ограничениями " +
                        "и правилами применения, примерно такого же объёма, как реальные описания " +
                        "searchKnowledge/webSearch/calculateDose в LiteRtLmClient.\n" +
                        "    параметр_один [строка] — что это такое и когда его заполнять\n" +
                        "    параметр_два [число] (опционально) — что это такое и когда его заполнять\n"
                )
            }
            append("\nПользователь: Что такое мнемоника?\nАссистент:")
        }
        val bigStart = System.currentTimeMillis()
        val bigAnswer = engine.ask(bigPrompt, maxOutputToken = 192)
        val bigMs = System.currentTimeMillis() - bigStart
        println("[агентский промпт] символов в промпте: ${bigPrompt.length}")
        println("[агентский промпт] ${bigMs}мс при том же потолке 192 (короткий промпт был ${biggerMs}мс)")
        println("[агентский промпт] токенов в сессии: ${engine.tokenCount()}")
        println("[агентский промпт] ответ: ${bigAnswer.take(200)}")
        println("======================================")

        engine.close()
    }
}
