package link.agroculturescare.llm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.toList
import link.agroculturescare.LLM_BACKEND
import kotlinx.coroutines.runBlocking
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Требует gemma-4-E2B-it.litertlm в context.filesDir на устройстве/эмуляторе —
 * файл слишком большой (2.6 ГБ) для assets/git, см. README.
 */
@RunWith(AndroidJUnit4::class)
class GemmaSmokeTest {

    @Test
    fun answersASimplePrompt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND))

        val answer = try {
            engine.ask("Reply with only the word: pong")
        } finally {
            engine.close()
        }

        assertTrue(answer.isNotBlank(), "Ожидали непустой ответ модели")
    }

    @Test
    fun remembersContextAcrossTurnsInTheSameSession() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND))

        val secondAnswer = try {
            engine.ask("Remember this word: Zorblax. Reply with only: ok")
            engine.ask("What was the word I asked you to remember? Reply with only that word.")
        } finally {
            engine.close()
        }

        assertTrue(
            secondAnswer.contains("Zorblax", ignoreCase = true),
            "Ожидали, что сессия помнит предыдущую реплику, получили: $secondAnswer",
        )
    }

    @Test
    fun streamsResponseAsMultipleChunks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND))

        val chunks = try {
            engine.askStream("Count from one to five.").toList()
        } finally {
            engine.close()
        }

        /*
         * Именно НЕСКОЛЬКО чанков: название теста обещает потоковую выдачу, а `isNotEmpty()`
         * принимал и один кусок целиком — то есть проходил бы, если бы стриминг выродился в
         * обычный ask() с ответом одним куском.
         */
        assertTrue(chunks.size > 1, "Ожидали поток из нескольких чанков, получили ${chunks.size}")
        assertTrue(chunks.joinToString("").isNotBlank(), "Ожидали непустой суммарный текст ответа")
    }
}
