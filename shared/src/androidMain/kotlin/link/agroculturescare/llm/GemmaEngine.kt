package link.agroculturescare.llm

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Потолок генерации на один ответ. Без него один вызов уходил в бесконечную генерацию и упирался
 * во внутренний 10-минутный дедлайн сессии LiteRT-LM (`DEADLINE_EXCEEDED`) — на eval-прогоне так
 * легли три вопроса из шести, см. docs/function-calling.md. 512 токенов покрывают и tool call
 * (десятки токенов), и наблюдавшиеся финальные ответы; более длинный ответ будет обрезан — это
 * осознанный размен на предсказуемое время вместо зависания.
 */
private const val MAX_OUTPUT_TOKENS = 512

/**
 * Размер контекстного окна. Без явного значения LiteRT-LM берёт дефолт модели — у Gemma 4 E2B это
 * оказалось 4096, и агент упирался в него тремя разными ошибками подряд
 * (`INVALID_ARGUMENT: ... 6022 >= 4096`, `FAILED_PRECONDITION: Prefill input length exceeds
 * available state`, `4329 >= 4096`), потому что один только заголовок промпта с описаниями
 * инструментов занимает ~2000 токенов.
 *
 * 8192 — то же значение, что в MiniRAG (`OLLAMA_NUM_CTX`), выбранное там по той же причине:
 * «с запасом относительно system prompt + до 6 chunks retrieved context + эхо tool result».
 * Цена — больше KV-cache, то есть больше памяти (см. docs/memory-profiling.md: набор целиком
 * не помещался в 4 ГБ, стенд подняли до 10 ГБ).
 */
internal const val MAX_CONTEXT_TOKENS = 8192

/**
 * temperature = 0: детерминированная генерация. Для агента это не вкусовщина — от неё напрямую
 * зависит, стабильно ли модель попадает в формат `<tool_call>{...}</tool_call>` (в MiniRAG у
 * агента ровно та же temperature = 0.0).
 */
private fun conversationConfig() = ConversationConfig(
    // topK = 1 + topP = 1.0 — та же жадная выборка, что и temperature = 0, просто заданная явно:
    // у SamplerConfig нет дефолтов для topK/topP, их приходится указывать.
    samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
    maxOutputToken = MAX_OUTPUT_TOKENS
)

/**
 * Обёртка над LiteRT-LM: держит одну [Conversation] (сессию) на весь свой жизненный цикл,
 * поэтому история диалога и KV-cache переживают несколько вызовов ask()/askStream() подряд.
 * Чтобы начать разговор с чистого листа (сбросить KV-cache) — [resetSession].
 */
class GemmaEngine(private val engine: Engine) : AutoCloseable {

    private var conversation: Conversation = engine.createConversation(conversationConfig())

    /**
     * [maxOutputToken] — потолок на конкретный вызов: у tool call и у финального ответа разные
     * потребности, а на медленном устройстве потолок напрямую определяет, уложится ли вызов во
     * внутренний дедлайн сессии LiteRT-LM.
     */
    fun ask(prompt: String, maxOutputToken: Int = MAX_OUTPUT_TOKENS): String =
        conversation.sendMessage(prompt, maxOutputToken = maxOutputToken).contents.toString()

    /** Каждый элемент потока — очередной кусок ответа (delta), а не накопленный текст целиком. */
    fun askStream(prompt: String): Flow<String> =
        conversation.sendMessageAsync(prompt, maxOutputToken = MAX_OUTPUT_TOKENS)
            .map { it.contents.toString() }

    /** Число токенов в KV-cache текущей сессии (prefill + decode) — растёт с каждым сообщением. */
    fun tokenCount(): Int = conversation.getTokenCount()

    /** Прерывает генерацию, если она сейчас идёт (например, отменили стрим). */
    fun cancel() = conversation.cancelProcess()

    /** Закрывает текущую сессию и открывает новую — история и KV-cache обнуляются. */
    fun resetSession() {
        conversation.close()
        conversation = engine.createConversation(conversationConfig())
    }

    override fun close() {
        conversation.close()
        engine.close()
    }

    companion object {
        // TODO: fromFile() assumes the model is already sitting in filesDir (adb push/run-as —
        // dev-only, see README). Play Store apps can't bundle a 2.6GB model in the APK/AAB (150MB
        // base limit), so prod needs an in-app HTTP download (progress, resumable, Wi-Fi-only
        // prompt) into filesDir before this is ever called — not implemented yet.
        fun fromFile(
            context: Context,
            modelFileName: String = "gemma-4-E2B-it.litertlm"
        ): GemmaEngine {
            val modelFile = File(context.filesDir, modelFileName)
            check(modelFile.exists()) {
                "Модель не найдена: ${modelFile.absolutePath} — см. README, как её туда положить"
            }
            val engine = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    maxNumTokens = MAX_CONTEXT_TOKENS
                )
            )
            engine.initialize()
            return GemmaEngine(engine)
        }
    }
}
