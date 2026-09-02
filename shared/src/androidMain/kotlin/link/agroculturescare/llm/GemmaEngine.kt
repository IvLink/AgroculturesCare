package link.agroculturescare.llm

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Обёртка над LiteRT-LM: держит одну [Conversation] (сессию) на весь свой жизненный цикл,
 * поэтому история диалога и KV-cache переживают несколько вызовов ask()/askStream() подряд.
 * Чтобы начать разговор с чистого листа (сбросить KV-cache) — [resetSession].
 */
class GemmaEngine(private val engine: Engine) : AutoCloseable {

    private var conversation: Conversation = engine.createConversation()

    fun ask(prompt: String): String =
        conversation.sendMessage(prompt).contents.toString()

    /** Каждый элемент потока — очередной кусок ответа (delta), а не накопленный текст целиком. */
    fun askStream(prompt: String): Flow<String> =
        conversation.sendMessageAsync(prompt).map { it.contents.toString() }

    /** Число токенов в KV-cache текущей сессии (prefill + decode) — растёт с каждым сообщением. */
    fun tokenCount(): Int = conversation.getTokenCount()

    /** Прерывает генерацию, если она сейчас идёт (например, отменили стрим). */
    fun cancel() = conversation.cancelProcess()

    /** Закрывает текущую сессию и открывает новую — история и KV-cache обнуляются. */
    fun resetSession() {
        conversation.close()
        conversation = engine.createConversation()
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
            val engine = Engine(EngineConfig(modelPath = modelFile.absolutePath, backend = Backend.CPU()))
            engine.initialize()
            return GemmaEngine(engine)
        }
    }
}
