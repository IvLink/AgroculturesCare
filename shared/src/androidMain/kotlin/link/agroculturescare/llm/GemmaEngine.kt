package link.agroculturescare.llm

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BenchmarkInfo
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Перевод конфига в тип LiteRT-LM. Живёт здесь, а не рядом с [LlmBackend], чтобы само
 * перечисление осталось без импортов LiteRT-LM и его можно было разбирать в host-тесте.
 *
 * `Backend.GPU()` параметров не принимает: какой именно API рантайм возьмёт под капотом
 * (OpenCL или Vulkan — в нативной библиотеке есть оба), решает ml_drift, а не мы.
 */
private fun LlmBackend.toLiteRt(): Backend = when (this) {
    LlmBackend.CPU -> Backend.CPU()
    LlmBackend.GPU -> Backend.GPU()
}

/**
 * Потолок генерации на один ответ. Без него один вызов уходил в бесконечную генерацию и упирался
 * во внутренний 10-минутный дедлайн сессии LiteRT-LM (`DEADLINE_EXCEEDED`) — на eval-прогоне так
 * легли три вопроса из шести, см. docs/function-calling.md. 512 токенов покрывают и tool call
 * (десятки токенов), и наблюдавшиеся финальные ответы; более длинный ответ будет обрезан — это
 * осознанный размен на предсказуемое время вместо зависания.
 */
private const val MAX_OUTPUT_TOKENS = 512

/**
 * Размер контекстного окна — и главный расход памяти во всём проекте.
 *
 * История: сначала значение не задавалось, LiteRT-LM брал дефолт модели (4096), и агент упирался
 * в него тремя ошибками подряд (`INVALID_ARGUMENT: ... 6022 >= 4096`, `FAILED_PRECONDITION:
 * Prefill input length exceeds available state`, `4329 >= 4096`). Окно подняли до 8192 по образцу
 * MiniRAG (`OLLAMA_NUM_CTX`), и на JVM с гигабайтами это ничего не стоило.
 *
 * На телефоне стоило. Замер `dumpsys meminfo` на пике загрузки Gemma:
 *
 *     maxNumTokens = 8192  ->  пик PSS 3813 МБ
 *     maxNumTokens = 4096  ->  пик PSS 2021 МБ
 *
 * То есть KV-cache под лишние 4096 токенов занимал 1.79 ГБ — больше, чем сама модель. Именно из-за
 * этого на POCO F3 (5.65 ГБ) падало всё, где эмбеддер и Gemma живут в одном процессе: пять тестов
 * подряд убивал lowmemorykiller, ни одного исключения в коде.
 *
 * Возврат к 4096 безопасен не потому, что «было же раньше», а потому что расход контекста с тех пор
 * упал: появились инкрементальная дельта вместо пересылки транскрипта, обрезка результата
 * инструмента до 1000 символов и вытеснение старой истории (всё в LiteRtLmClient). Проверено на
 * самых тяжёлых вопросах eval-набора — тех самых RAG+web, на которых окно и переполнялось.
 *
 * Если окно снова понадобится расширить, поднимать надо ИЗМЕРЯЯ: цена линейна и составляет
 * примерно 440 КБ на токен.
 */
internal const val MAX_CONTEXT_TOKENS = 4096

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
 * Один файл весов на оба бэкенда.
 *
 * У litert-community есть отдельная GPU-сборка `gemma-4-E2B-it-gpu.litertlm` — на 580 МБ легче и
 * с виду ровно то, что нужно. На POCO F3 она выдаёт мусор: вперемешку деванагари, иероглифные
 * скобки и обрывки слов (`<удаफ्राЦена/>`). Виноват не Adreno: тот же GPU-бэкенд на ЭТИХ весах
 * отвечает связно, см. GpuWeightsProbeTest — проба гоняет один вопрос тремя парами
 * «бэкенд + веса» и разделяет причины.
 *
 * Поэтому GPU работает на CPU-сборке, а `-gpu` файл не используется вовсе.
 */
private const val MODEL_FILE_NAME = "gemma-4-E2B-it.litertlm"

/**
 * Обёртка над LiteRT-LM: держит одну [Conversation] (сессию) на весь свой жизненный цикл,
 * поэтому история диалога и KV-cache переживают несколько вызовов ask()/askStream() подряд.
 * Чтобы начать разговор с чистого листа (сбросить KV-cache) — [resetSession].
 */
class GemmaEngine(private val engine: Engine, val backend: LlmBackend = LlmBackend.CPU) : AutoCloseable {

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

    /**
     * Замер самого рантайма: скорость префилла и декодирования, время до первого токена.
     *
     * Нужен, потому что сравнивать CPU и GPU по секундомеру вокруг ask() — значит мерить сумму
     * префилла, генерации и накладных расходов теста, а выигрыш у GPU распределён по этим частям
     * неравномерно (префилл параллелится, декодирование — нет). Здесь цифры разделены, и считает
     * их сам LiteRT-LM.
     *
     * Заполняется, только если ДО создания движка выставлен `ExperimentalFlags.enableBenchmark`;
     * иначе поля нулевые. Флаг выставляют пробы, а не приложение: это диагностика, и включать её
     * в продукте значило бы платить за замеры, которые никто не читает.
     */
    @OptIn(ExperimentalApi::class)
    fun benchmark(): BenchmarkInfo = conversation.getBenchmarkInfo()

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
            backend: LlmBackend = LlmBackend.CPU,
            modelFileName: String = MODEL_FILE_NAME
        ): GemmaEngine {
            val modelFile = File(context.filesDir, modelFileName)
            check(modelFile.exists()) {
                "Модель не найдена: ${modelFile.absolutePath} — см. README, как её туда положить"
            }
            val engine = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = backend.toLiteRt(),
                    maxNumTokens = MAX_CONTEXT_TOKENS
                )
            )
            engine.initialize()
            return GemmaEngine(engine, backend)
        }
    }
}
