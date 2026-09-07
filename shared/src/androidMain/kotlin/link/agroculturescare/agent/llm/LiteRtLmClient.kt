package link.agroculturescare.agent.llm

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.ResponseMetaInfo
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.MAX_CONTEXT_TOKENS

private const val TOOL_CALL_OPEN = "<tool_call>"
private const val TOOL_CALL_CLOSE = "</tool_call>"
/*
 * isLenient — не послабление ради удобства, а разбор реальной выдачи: модель пишет ключ без
 * кавычек (`{query: "антракноз"}` вместо `{"query": ...}`). Строгий парсер на этом падал, и вызов
 * терялся целиком.
 */
private val TOOL_CALL_JSON = Json { ignoreUnknownKeys = true; isLenient = true }

/** Любая разметка вида <tool_call>, </tool_call> и её опечатки вроде <tool_call|>. */
private val TOOL_CALL_TAG_REGEX = Regex("</?tool_call[^>]*>")

/**
 * Начало голого вызова без открывающего тега — где угодно в тексте, не только в его начале.
 *
 * Варианты ключа перечислены те же, что в [CALL_HEADER_REGEX] и [TOOL_NAME_KEYS]: раньше здесь
 * стояло буквальное `{"tool"`, и вызов с ключом `tool_name` не находился вовсе.
 */
private val BARE_TOOL_CALL_REGEX = Regex("""\{\s*"tool(?:_call|_name)?"\s*:""")

/**
 * Псевдо-теги, которыми модель заканчивает вызов вместо `</tool_call>`: `</args>` — дословная
 * выдача eval-прогона. TOOL_CALL_TAG_REGEX их не ловит, потому что имя тега там другое.
 */
private val TAG_REMNANT_REGEX = Regex("""</?[A-Za-z][A-Za-z0-9_-]*\s*[|/]?>""")

/**
 * Потолок на вклад ОДНОГО результата инструмента в контекст.
 *
 * Арифметика от ИЗМЕРЕННОЙ шапки, а не от оценки. Замер `tokenCount` на реальном прогоне:
 * системный промпт с инструкциями по инструментам — 5340 символов и ровно 1537 токенов. Прежний
 * расчёт брал те же символы по оценке 2 символа/токен и получал 2670 — завышение на 1100 токенов,
 * то есть треть окна, которой на самом деле не было потрачено.
 *
 * Отсюда общий потолок на ОДИН результат — 2000 символов: целая запись справочника (все разделы
 * одной болезни, ~1900 символов после сжатия шапок фрагментов) доходит до модели ЦЕЛИКОМ.
 *
 * Было 1000, и это оказалось не пределом модели, а следствием завышенной стоимости шапки. Живой
 * вопрос «чем лечить» получал ответ без мер борьбы: раздел просто не доезжал.
 *
 * Этот потолок — слепой предохранитель: он режет по хвосту любой результат, включая тот, чья
 * структура клиенту неизвестна. Инструмент, который знает форму своей выдачи, обязан уложиться в
 * СВОЙ бюджет сам (см. ниже) — тогда до слепой обрезки дело не доходит.
 *
 * Это грубая мера последней надежды: обрезка бьёт по хвосту вслепую. Инструмент, который знает
 * структуру своего результата, обязан уложиться в этот бюджет сам и сказать модели, чего в нём не
 * хватает, — см. buildContext. На вопросе «чем лечить крапчатость листьев» слепая обрезка молча
 * унесла разделы «Симптомы» и «Меры борьбы», и модель ответила про переносчика.
 */
internal const val MAX_TOOL_RESULT_CHARS = 2000

/**
 * Бюджет searchKnowledge — самого содержательного инструмента. Его выдача это текст справочника,
 * ради которого всё и затевалось, поэтому он получает весь общий потолок.
 */
const val KNOWLEDGE_RESULT_CHARS = MAX_TOOL_RESULT_CHARS

/**
 * Бюджет webSearch. Считан от того, что в нём должно поместиться: пять товарных предложений — как в
 * MiniRAG (WEB_SEARCH_DEFAULT_LIMIT = 5).
 *
 * Одно предложение — это номер, название, цена и магазин, около 120 символов. Ссылки в нём нет:
 * модель их всё равно не переписывает (см. WebSearchCitations), а один URL Google Shopping стоил
 * дороже, чем всё остальное предложение вместе. 900 символов держат пять с запасом.
 *
 * Было 1000 ВМЕСТЕ с URL, и в них влезало ДВА предложения из пяти: пользователь видел два товара
 * там, где поиск нашёл пять. Остальные отрезались молча.
 *
 * Сумма бюджетов важна: к моменту финального ответа в окне лежат ОБА результата — из справочника и
 * из веба, — рядом с шапкой. Не поместятся — клиент сделает ре-рендер и ужмёт старый результат до
 * [COMPACT_TOOL_RESULT_CHARS], то есть выбросит то, что нашёл поиск. Проверяет HistoryBudgetTest.
 */
const val WEB_RESULT_CHARS = 900

/**
 * До скольки символов ужимается СТАРЫЙ результат инструмента, когда бюджет истории связал.
 *
 * Раньше он просто выбрасывался целиком, и это оказалось причиной зацикливания агента. Арифметика:
 * окно 4096 минус 512 на генерацию — 3584 токена, по 2 символа это 7168; системный промпт с
 * описанием инструментов занимает ~4900, на всю историю остаётся ~2270 символов. При
 * [MAX_TOOL_RESULT_CHARS] = 1000 это ДВА результата. Третий вытеснял первый, модель переставала
 * видеть, что уже искала «Карбіон», и запрашивала его снова — и так по кругу, пока не кончались
 * итерации (eval-вопрос [8], воспроизведено дважды).
 *
 * 250 символов хватает, чтобы помнить сам факт и заголовок выдачи — то есть чтобы не повторять
 * запрос, — и при этом в тот же бюджет влезает вдвое больше ходов.
 */
private const val COMPACT_TOOL_RESULT_CHARS = 250

/** Запас под генерацию (см. MAX_OUTPUT_TOKENS в GemmaEngine) — её тоже надо куда-то положить. */
private const val GENERATION_HEADROOM_TOKENS = 512

/*
 * Окно берём из GemmaEngine, а не дублируем числом здесь: раньше оно было дефолтным (4096) и
 * агент упирался в него на реальных вопросах. Если размер окна поменяется, бюджет обязан
 * поменяться вместе с ним, иначе клиент снова начнёт слать больше, чем влезает.
 */
private const val CONTEXT_BUDGET_TOKENS = MAX_CONTEXT_TOKENS - GENERATION_HEADROOM_TOKENS

/**
 * Символов на токен — оценка, по которой считается весь бюджет контекста.
 *
 * Не угадана, а снята с движка. `GemmaEngine.tokenCount()` печатается рядом с длиной отправленного
 * текста (см. execute), и на реальном прогоне агента вышло:
 *
 *     полный рендер: 4637 символов -> 1348 токенов   = 3.44
 *     дельта:        1051 символ   ->  378 токенов   = 2.78
 *
 * Здесь стояло 2 — «заведомо пессимистично, ошибка в безопасную сторону». Ошибка действительно шла
 * в безопасную сторону, но цена оказалась велика: бюджет занижался в 1.4-1.7 раза, и результат
 * поиска ужимался до 1000 символов там, где помещалось 2500. На живом вопросе это выглядело как
 * ответ без мер борьбы — раздел просто не доезжал (см. docs/rag-cross-contamination.md).
 *
 * Разброс огромен и зависит от содержимого: шапка с инструкциями и JSON — это латиница и разметка
 * (3.4-3.5), русский текст справочника — вдвое дороже (2.0-2.4). Одним числом обе части честно не
 * описать, поэтому здесь стоит 2.0 — нижняя граница наблюдаемого, то есть безопасная для ОЦЕНКИ
 * того, что мы собираемся отправить. Попытка поставить 2.5 «ради экономии» кончилась ре-рендером
 * на 8393 символа = 3450 токенов из 3584: модель осталась почти без места на генерацию и выдала
 * битый вызов инструмента вместо ответа.
 *
 * Стоимость шапки при этом НЕ оценивается, а измерена (см. MAX_TOOL_RESULT_CHARS): именно её
 * завышение и морило бюджет.
 */
private const val CHARS_PER_TOKEN = 2.0

/**
 * Сколько вызовов инструментов исполняем из одного ответа модели. ОДИН — и это не экономия окна, а
 * порядок работы.
 *
 * Было два, и агент звал searchKnowledge и webSearch ОДНОВРЕМЕННО: в логе оба «Executing tool»
 * стоят с разницей в 0.15 с. Значит, товарный запрос составлялся вслепую — до того, как поиск по
 * справочнику скажет, что это за болезнь и кто её переносит. Для вирусной болезни это гарантированно
 * мусор: фунгицида против вируса не существует, искать надо инсектицид против переносчика, а
 * переносчика знает только справочник.
 *
 * В MiniRAG такой проблемы не было по построению: там Ollama с НАТИВНЫМ function calling выдаёт по
 * одному вызову за ход, и следующий вызов модель составляет, уже видя результат предыдущего.
 * Prompted tool calling этого не гарантирует, поэтому очередь задаём мы.
 *
 * Модель по-прежнему вправе просить сколько угодно: на вопросе о четырёх препаратах она запрашивала
 * 4 × searchKnowledge, затем 4 × webSearch. Лишние отсекаются, и она запрашивает их следующим ходом
 * — итераций хватает (см. maxIterations в AgentModule).
 */
private const val MAX_TOOL_CALLS_PER_RESPONSE = 1

/**
 * Символов на токен В ШАПКЕ — системном промпте и инструкции по инструментам.
 *
 * Отдельное число, потому что шапка стоит принципиально дешевле остального текста: это наши
 * инструкции с латиницей, JSON и разметкой. Замер `tokenCount` на реальных прогонах: 5340 -> 1537,
 * 5322 -> 1511, 5361 -> 2029 (последний — с длинным вопросом пользователя внутри). Диапазон
 * 2.6-3.5, берём 2.6 — нижнюю границу, ошибка снова в безопасную сторону.
 *
 * Считать шапку по общей оценке 2.0 было ошибкой, и дорогой: 5300 символов превращались в 2650
 * токенов вместо реальных 1550, и на историю оставалось меньше, чем нужно ОДНОМУ результату
 * инструмента. Любой второй вызов на ходу вынуждал ре-рендер, а тот ужимал результат поиска до
 * [COMPACT_TOOL_RESULT_CHARS] — то есть выбрасывал ровно то, что нашлось. Живой eval-вопрос [5]
 * («крапчатость листьев, чем лечить, что по стоимости») так и терял меры борьбы.
 */
private const val HEADER_CHARS_PER_TOKEN = 2.6

/**
 * Сколько символов истории (вопрос и результаты инструментов) влезет рядом с шапкой длиной
 * [headerChars].
 *
 * Две разные оценки в одной формуле — не небрежность, а суть: шапку надо перевести в токены по ЕЁ
 * цене, а остаток вернуть в символы по цене РУССКОГО текста, который в эту историю ляжет.
 */
/**
 * Длина шапки — системный промпт, инструкция по формату вызова и описания трёх инструментов.
 *
 * Не вычисляется в тесте: собрать её там значило бы продублировать сборку промпта и проверять
 * копию вместо оригинала. Поэтому число живёт здесь, а [renderPrompt] сверяет с ним реальную длину
 * на каждом полном рендере и ругается в лог, если промпт разросся. Так оно не может тихо устареть.
 *
 * На это число опирается HistoryBudgetTest: от него зависит, поместятся ли рядом с шапкой оба
 * результата инструментов к моменту финального ответа.
 */
internal const val MEASURED_HEADER_CHARS = 4400

internal fun historyBudgetChars(headerChars: Int): Int {
    val headerTokens = (headerChars / HEADER_CHARS_PER_TOKEN).toInt()
    return ((CONTEXT_BUDGET_TOKENS - headerTokens).coerceAtLeast(0) * CHARS_PER_TOKEN).toInt()
}

/**
 * Мост между Koog (framework function calling: [ai.koog.agents.core.agent.AIAgent], [ToolDescriptor])
 * и [GemmaEngine] (голый text-in/text-out через LiteRT-LM, без нативного structured tool calling —
 * в отличие от Ollama+gemma4 в MiniRAG, см. [[project_plan_context]]).
 *
 * Реализует tool calling через промпт: рендерит список [ToolDescriptor] в текстовую инструкцию с
 * форматом `<tool_call>{"tool": "...", "args": {...}}</tool_call>`.
 *
 * Сессия движка переиспользуется между шагами одного запуска агента: на первом шаге уходит полный
 * рендер (системный промпт + инструменты + вопрос), дальше — только НОВОЕ (результат инструмента),
 * потому что предыдущие ходы уже лежат в KV-cache [Conversation]. Свой предыдущий ответ модели
 * в дельту не попадает: он там уже есть как её собственная генерация.
 *
 * Так было не всегда: сначала на каждый шаг делался resetSession() и весь transcript слался
 * заново. На eval-прогоне это дало 10-17 минут на вопрос и упор во внутренний 10-минутный дедлайн
 * сессии LiteRT-LM (`DEADLINE_EXCEEDED`), потому что префилл рос с каждым шагом — см.
 * docs/function-calling.md.
 *
 * Если история разошлась с тем, что видела сессия (новый вопрос, ветка агента, откат), клиент
 * честно сбрасывает сессию и шлёт всё заново — см. [continuationDelta].
 *
 * Надёжность самого prompted tool calling для 2B-модели (Gemma 4 E2B) не гарантирована в отличие от
 * моделей с нативной поддержкой function calling — это проверяется вживую (см. AgentIntegrationTest),
 * а не считается решённым только по факту компиляции.
 */
class LiteRtLmClient(private val engine: GemmaEngine) : LLMClient() {

    /*
     * GemmaEngine с его единственной Conversation — общий синглтон, а состояние сессии здесь
     * инкрементальное: два параллельных запуска агента затёрли бы контекст друг друга.
     */
    private val mutex = Mutex()

    /** Сообщения Koog, уже скормленные текущей сессии движка. */
    private var fedMessages: List<Message> = emptyList()

    /**
     * Самый содержательный текст, который модель написала за текущий запуск агента.
     *
     * Нужен, потому что Koog выбрасывает текст сообщения, если в том же сообщении есть вызов
     * инструмента. Живой случай: на вопрос «чем лечить жёлтую курчавость» модель выдала полный
     * ответ с мерами борьбы и ДОПИСАЛА в конце `<tool_call>webSearch{...}</call>` — про цены, о
     * которых не спрашивали, да ещё с битым закрывающим тегом. Koog увидел вызов, счёл сообщение
     * промежуточным, пошёл на следующий круг, упёрся в окно и выдал наружу пустоту. Готовый ответ
     * при этом уже существовал.
     */
    private var bestProse: String = ""

    /**
     * Сколько вызовов последнего ответа модели мы отбросили сверх лимита.
     *
     * Молча отбрасывать нельзя. Модель просит searchKnowledge и webSearch одним ходом, получает
     * результат ТОЛЬКО поиска — и, не зная, что второй вызов не выполнялся, отвечает «конкретные
     * цены я назвать не могу, уточните запрос». Замерено на вопросе про вершинную гниль: агент
     * сходил в справочник, за ценами не вернулся и предложил пользователю спросить ещё раз.
     */
    private var droppedCalls: Int = 0

    /** Инструменты, реально вызванные за текущий запуск, и был ли уже подан толчок. */
    private val calledTools = mutableSetOf<String>()
    private var nudged = false

    /** Начало запуска: состояние предыдущего вопроса к нему отношения не имеет. */
    fun beginRun() {
        bestProse = ""
        calledTools.clear()
        nudged = false
    }

    /** Лучший текст этого запуска — страховка на случай, если наружу вышло пусто или исключение. */
    fun bestProse(): String = bestProse

    override fun llmProvider(): LLMProvider = LiteRtLmProvider

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Message.Assistant = mutex.withLock {
        val delta = continuationDelta(fedMessages, prompt.messages)
        val deltaText = delta?.let { renderDelta(it, droppedCalls) }

        /*
         * Продолжать сессию можно, только пока новый ход помещается в оставшееся окно. Иначе
         * начинается ре-рендер с урезанной историей: сессия сбрасывается, старые результаты
         * инструментов отбрасываются, вопрос пользователя сохраняется.
         */
        val fitsInSession = deltaText != null &&
            engine.tokenCount() + (deltaText.length / CHARS_PER_TOKEN).toInt() <= CONTEXT_BUDGET_TOKENS

        val text = if (fitsInSession) {
            deltaText
        } else {
            engine.resetSession()
            renderPrompt(prompt, tools)
        }

        var rawResponse = engine.ask(text)
        fedMessages = prompt.messages

        /*
         * Модель регулярно ОБЪЯВЛЯЕТ вызов вместо того, чтобы его сделать: «Поскольку вы
         * спрашивали о стоимости, я могу поискать, но для этого потребуется инструмент webSearch».
         * Правило «не пиши "я могу поискать"» есть и в системном промпте, и в напоминании к каждой
         * дельте — 2B-модель его всё равно нарушает.
         *
         * Поэтому один раз за запуск отвечаем ей прямо: инструмент назван, но не вызван — вызови.
         * Это толчок, а не подделка: аргументы придумывает по-прежнему модель, и если инструмент
         * ей на самом деле не нужен, она отвечает текстом, как и раньше.
         */
        val announced = announcedButNotCalled(rawResponse, tools.map { it.name } - calledTools)
        if (announced != null && !nudged) {
            nudged = true
            println("толчок: модель назвала $announced, но не вызвала его")
            /*
             * Без образца формата: он уже есть в шапке, а рядом с текстом модель его копирует в
             * ответ пользователю (см. renderDelta).
             */
            rawResponse = engine.ask(
                "Ты пообещал поискать, но инструмент не вызвал. Вызови $announced сейчас. " +
                    "Если он не нужен — ответь по существу, не упоминая инструменты.\nАссистент:"
            )
        }

        // Разбираем один раз без лимита, а лимит применяем здесь: заодно видно, сколько отброшено.
        val allCalls = parseAssistantMessage(rawResponse, tools.map { it.name }, maxCalls = Int.MAX_VALUE)
            .parts.filterIsInstance<MessagePart.Tool.Call>()
        droppedCalls = (allCalls.size - MAX_TOOL_CALLS_PER_RESPONSE).coerceAtLeast(0)
        allCalls.take(MAX_TOOL_CALLS_PER_RESPONSE).forEach { calledTools += it.tool }
        val parsed = if (allCalls.isEmpty()) {
            Message.Assistant(content = stripToolCallMarkup(rawResponse), metaInfo = ResponseMetaInfo.Empty)
        } else {
            Message.Assistant(
                parts = allCalls.take(MAX_TOOL_CALLS_PER_RESPONSE),
                metaInfo = ResponseMetaInfo.Empty
            )
        }

        val prose = stripToolCallMarkup(rawResponse).trim()
        if (prose.length > bestProse.length) bestProse = prose

        println("========== LiteRtLmClient ==========")
        /*
         * Токены печатаем не для красоты: весь бюджет контекста считается по оценке
         * CHARS_PER_TOKEN, а она угадана. Рядом с реальным tokenCount видно, насколько оценка
         * расходится с действительностью и сколько окна мы недоиспользуем.
         */
        println(
            "продолжение сессии: $fitsInSession, отправлено символов: ${text.length}, " +
                "токенов в сессии: ${engine.tokenCount()} (символов на токен: " +
                "${"%.2f".format(if (engine.tokenCount() > 0) text.length.toDouble() / engine.tokenCount() else 0.0)})"
        )
        println("raw response: $rawResponse")
        println("=====================================")
        parsed
    }

    override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
        throw UnsupportedOperationException("Модерация не поддерживается для on-device LiteRT-LM")

    /** GemmaEngine — общий Koin-синглтон (см. RagModule/AgentModule), его закрывает граф DI, не клиент. */
    override fun close() = Unit
}

/**
 * Что именно осталось досказать модели, если продолжать текущую сессию, или null — если продолжать
 * нельзя и нужен полный ре-рендер с [GemmaEngine.resetSession].
 *
 * Продолжаем только когда новая история — строгое продолжение уже скормленной (префикс совпал).
 * Ассистентские сообщения из дельты выбрасываются: это выход самой модели, он уже в KV-cache
 * сессии, и повторная отправка удвоила бы его в контексте.
 */
/** Слова, которыми модель предваряет НЕсделанный вызов. Все — из живых прогонов. */
private val ANNOUNCEMENT_MARKERS =
    listOf("потребуется", "могу поиск", "могу найти", "могу предостав", "нужно воспользоваться",
        "нужен инструмент", "уточните", "проведу поиск", "выполню поиск", "поищу")

/**
 * Инструмент, который модель назвала в тексте, но не вызвала, — или null.
 *
 * Ищем только среди НЕвызванных за этот запуск: упоминание уже отработавшего инструмента («я искал
 * через searchKnowledge, но ничего не нашёл») — нормальная часть ответа, а не забытый вызов.
 */
internal fun announcedButNotCalled(rawText: String, toolNames: List<String>): String? {
    if (toolNames.isEmpty()) return null
    if (rawText.contains(TOOL_CALL_OPEN) || BARE_TOOL_CALL_REGEX.containsMatchIn(rawText)) return null
    val lowered = rawText.lowercase()

    /*
     * Имя ещё не вызванного инструмента в тексте — само по себе признак несделанного вызова, без
     * оглядки на формулировку. Формулировки не кончаются: «потребуется инструмент webSearch»,
     * «пожалуйста, используйте инструмент webSearch», «я могу поискать». Перечислять их все —
     * заведомо проигранная гонка, а уже отработавший инструмент в этот список не попадает
     * (см. calledTools), так что фраза «я искал через searchKnowledge, но не нашёл» толчка не
     * вызовет.
     */
    toolNames.firstOrNull { it.lowercase() in lowered }?.let { return it }

    /*
     * Имени нет вовсе — «я могу поискать информацию в справочнике» (eval-вопрос [5]). Тут уже
     * нужна формулировка, а какой инструмент имелся в виду, решит сама модель.
     */
    if (ANNOUNCEMENT_MARKERS.none { it in lowered }) return null
    return toolNames.first()
}

internal fun continuationDelta(
    fedMessages: List<Message>,
    promptMessages: List<Message>
): List<Message>? {
    if (fedMessages.isEmpty()) return null
    if (promptMessages.size <= fedMessages.size) return null
    if (promptMessages.take(fedMessages.size) != fedMessages) return null

    val delta = promptMessages.drop(fedMessages.size).filterNot { it is Message.Assistant }
    return delta.ifEmpty { null }
}

internal fun truncate(output: String, limit: Int = MAX_TOOL_RESULT_CHARS): String =
    if (output.length <= limit) output else output.take(limit) + "… [обрезано, не поместилось в контекст]"

private fun renderDelta(messages: List<Message>, droppedCalls: Int): String = buildString {
    messages.forEach { message -> appendLine(renderMessage(message)) }
    /*
     * Прямо говорим, что часть запрошенного не выполнена. Без этой строки модель считает, что
     * получила всё, о чём просила, и отвечает по половине данных, предлагая пользователю уточнить
     * запрос вместо того, чтобы доспросить инструмент самой.
     */
    if (droppedCalls > 0) {
        appendLine(
            "Выполнен только первый из запрошенных вызовов. Остальные ($droppedCalls) НЕ выполнены. " +
                "Если они всё ещё нужны для ответа — запроси их сейчас, по одному."
        )
    }
    /*
     * Напоминание про инструменты в КАЖДОЙ дельте.
     *
     * Инкрементальная отправка экономит префилл, но у неё есть цена: на втором ходу модель видит
     * только результат инструмента и «Ассистент:» — а формат вызова и список инструментов остались
     * в начале сессии, за тысячей токенов. 2B-модель туда не дотягивается и ведёт себя так, будто
     * инструментов больше нет: на вопросе «вершинная гниль, какие препараты и стоимость» она
     * сходила в справочник, а за ценами не пошла и написала «уточните запрос».
     *
     * Просить здесь же «ответь на ВЕСЬ вопрос целиком» пробовали — стало хуже: модель принималась
     * пересказывать весь контекст справочника дословно, упиралась в потолок вывода на середине
     * фразы и до цен не доходила вовсе. Замерено, строка убрана.
     *
     * И ещё короче, чем хотелось: в первой версии напоминание содержало образец формата вызова.
     * Модель скопировала его В ОТВЕТ пользователю — «вызовизть его СЕЙЧАС в формате {"tool"...}»
     * (eval-вопрос [3]). Никаких примеров разметки здесь быть не должно: формат уже в шапке, а
     * рядом с результатом инструмента он превращается в текст, который модель дословно повторяет.
     */
    appendLine(
        "Если для полного ответа нужен ещё инструмент — вызови его сейчас, не предлагая " +
            "пользователю уточнить запрос."
    )
    append("Ассистент:")
}

private fun renderPrompt(prompt: Prompt, tools: List<ToolDescriptor>): String {
    val header = buildString {
        prompt.messages.filterIsInstance<Message.System>().forEach { system ->
            appendLine(system.textContent())
            appendLine()
        }
        if (tools.isNotEmpty()) {
            appendLine(renderToolsInstructions(tools))
            appendLine()
        }
    }

    if (header.length > MEASURED_HEADER_CHARS) {
        println(
            "ВНИМАНИЕ: шапка выросла до ${header.length} символов при заложенных " +
                "$MEASURED_HEADER_CHARS. Бюджет истории посчитан от меньшего числа — обнови " +
                "MEASURED_HEADER_CHARS и проверь HistoryBudgetTest."
        )
    }

    val history = trimHistory(
        messages = prompt.messages.filterNot { it is Message.System },
        budgetChars = historyBudgetChars(header.length)
    )

    return buildString {
        append(header)
        history.forEach { line -> appendLine(line) }
        append("Ассистент:")
    }
}

/**
 * Оставляет исходный вопрос пользователя и столько последних ходов, сколько влезает в бюджет.
 *
 * Возвращает уже отрисованные строки, а не сообщения, потому что решение «сколько оставить» и
 * решение «насколько подробно» — одно и то же решение: старый результат инструмента не
 * выбрасывается, а ужимается до [COMPACT_TOOL_RESULT_CHARS] и только потом, если и так не влез,
 * отбрасывается вместе со всем, что старше.
 *
 * Так было не всегда. Раньше старое просто выбрасывалось, и агент зацикливался: факт «Карбіон уже
 * искали» исчезал из контекста, модель запрашивала его заново, каждый круг съедал два шага из
 * двенадцати, и вопрос падал по maxIterations. Сжатие вместо выбрасывания держит вдвое больше
 * ходов в том же окне — см. [COMPACT_TOOL_RESULT_CHARS].
 *
 * Это по-прежнему не суммаризация: ужатое ужато, отброшенное потеряно. Для длинных диалогов
 * понадобится честное сжатие истории (в Koog для этого есть HistoryCompressionStrategy).
 */
internal fun trimHistory(messages: List<Message>, budgetChars: Int): List<String> {
    if (messages.isEmpty()) return emptyList()

    val question = renderMessage(messages.first())
    var used = question.length
    val recent = ArrayDeque<String>()

    for (message in messages.drop(1).reversed()) {
        val full = renderMessage(message)
        if (used + full.length + 1 <= budgetChars) {
            recent.addFirst(full)
            used += full.length + 1
            continue
        }
        /*
         * Полностью не влез — пробуем ужатым. Помогает только результатам инструментов: у всего
         * остального renderMessage от лимита не зависит и вернёт ту же строку, тогда обрываем.
         */
        val compact = renderMessage(message, COMPACT_TOOL_RESULT_CHARS)
        if (compact.length == full.length || used + compact.length + 1 > budgetChars) break
        recent.addFirst(compact)
        used += compact.length + 1
    }

    return listOf(question) + recent
}

private fun renderToolsInstructions(tools: List<ToolDescriptor>): String = buildString {
    appendLine("У тебя есть доступ к инструментам. Чтобы вызвать инструмент, ответь СТРОГО в формате:")
    appendLine("<tool_call>{\"tool\": \"имя_инструмента\", \"args\": {...}}</tool_call>")
    appendLine("Не добавляй никакого другого текста рядом с этим тегом, если вызываешь инструмент.")
    /*
     * Формулировка проверена вживую, и «улучшать» её без замера нельзя.
     *
     * Пробовали заменить на «вызывай РОВНО ОДИН инструмент» — в расчёте на то, что весь пойманный
     * за день брак разбора это формы ПАКЕТА вызовов, а одиночный вызов модель пишет корректно.
     * Вышло наоборот: модель перестала попадать в формат вовсе и начала выносить имя инструмента
     * ЗА пределы JSON — `<tool_call>searchKnowledge,{"query": "фитофтороз"}</tool_call>`. Пять
     * вопросов eval-набора из десяти вернули невыполненный вызов вместо ответа.
     *
     * Урок не в конкретных словах: 2B-модель держится за образец рядом с примером формата, и
     * перефразировка соседней строки её сбивает. Менять — только с прогоном eval, и смотреть на
     * ответы, а не на зелёный цвет.
     */
    appendLine(
        "За один ответ выполняется не больше $MAX_TOOL_CALLS_PER_RESPONSE вызовов. Если нужно " +
            "больше — запроси ОСТАВШИЕСЯ следующим ответом, не повторяя уже выполненные."
    )
    /*
     * Здесь было ещё одно предложение — «следующий вызов составляй, уже видя результат
     * предыдущего». Убрано после eval-прогона: три вопроса из десяти вернули сырой вызов новой,
     * невиданной формы `searchKnowledge,query="..."/>` — то есть модель снова перестала попадать в
     * формат. Ровно то, о чём предупреждает комментарий выше, и предупреждение оказалось верным
     * второй раз подряд. Очерёдность объясняется в системном промпте и в напоминании к дельте —
     * подальше от образца формата.
     */
    appendLine("Если ни один инструмент не нужен, ответь обычным текстом без тега <tool_call>.")
    appendLine()
    appendLine("Доступные инструменты:")
    tools.forEach { tool ->
        appendLine("- ${tool.name}: ${tool.description}")
        tool.requiredParameters.forEach { param -> appendLine(renderParameter(param, optional = false)) }
        tool.optionalParameters.forEach { param -> appendLine(renderParameter(param, optional = true)) }
    }
}

private fun renderParameter(param: ToolParameterDescriptor, optional: Boolean): String {
    val suffix = if (optional) " (опционально)" else ""
    return "    ${param.name} [${renderType(param.type)}]$suffix — ${param.description}"
}

private fun renderType(type: ToolParameterType): String = when (type) {
    is ToolParameterType.String -> "строка"
    is ToolParameterType.Integer -> "целое число"
    is ToolParameterType.Float -> "число"
    is ToolParameterType.Boolean -> "булево"
    is ToolParameterType.Null -> "null"
    is ToolParameterType.Enum -> "один из: ${type.entries.joinToString(", ")}"
    is ToolParameterType.List -> "массив (${renderType(type.itemsType)})"
    is ToolParameterType.Object -> "объект"
    is ToolParameterType.AnyOf -> "один из нескольких типов"
}

internal fun renderMessage(
    message: Message,
    toolResultLimit: Int = MAX_TOOL_RESULT_CHARS
): String = when (message) {
    is Message.User -> {
        val toolResults = message.parts.filterIsInstance<MessagePart.Tool.Result>()
        if (toolResults.isNotEmpty()) {
            toolResults.joinToString("\n") { "Результат инструмента [${it.tool}]: ${truncate(it.output, toolResultLimit)}" }
        } else {
            "Пользователь: ${message.textContent()}"
        }
    }

    is Message.Assistant -> {
        val toolCalls = message.parts.filterIsInstance<MessagePart.Tool.Call>()
        if (toolCalls.isNotEmpty()) {
            toolCalls.joinToString("\n") { call ->
                "Ассистент: <tool_call>{\"tool\": \"${call.tool}\", \"args\": ${call.args}}</tool_call>"
            }
        } else {
            "Ассистент: ${message.textContent()}"
        }
    }

    is Message.System -> ""
}

/**
 * [toolNames] нужны для одной конкретной формы брака — имени инструмента ЗА пределами JSON:
 *
 *     <tool_call>webSearch{query: "фунгицид для томата купить"}</tool_call>
 *     <tool_call>searchKnowledge,{"query": "фитофтороз томата"}</tool_call>
 *
 * Опознать такое по одной только форме нельзя: «слово, за которым идёт `{`» встречается и в
 * обычном тексте. Поэтому сверяемся со списком реальных инструментов — он есть у вызывающего кода
 * (Koog передаёт его в execute). Пустой список по умолчанию оставлен для host-тестов, которые
 * проверяют формы, не зависящие от имён.
 */
/**
 * [maxCalls] отделён от разбора намеренно: сколько вызовов МОЖНО распознать и сколько мы решили
 * ИСПОЛНИТЬ — разные вопросы. Разбор обязан понимать пакет из пяти вызовов (модель их пишет, и
 * половина пойманных форм брака — именно про пакеты), а исполняем мы один, чтобы следующий вызов
 * составлялся уже по результату предыдущего. Слив это в одну функцию, мы бы не смогли проверить
 * разбор пакета, не отключив политику.
 */
internal fun parseAssistantMessage(
    rawText: String,
    toolNames: List<String> = emptyList(),
    maxCalls: Int = MAX_TOOL_CALLS_PER_RESPONSE
): Message.Assistant {
    val toolCalls = extractToolCallPayloads(rawText, toolNames)
        .flatMap { parseToolCalls(it, toolNames) }
        .take(maxCalls)

    return if (toolCalls.isNotEmpty()) {
        Message.Assistant(parts = toolCalls, metaInfo = ResponseMetaInfo.Empty)
    } else {
        /*
         * Разметку вырезаем даже когда распарсить не удалось: иначе сырой <tool_call>...
         * уходит пользователю как финальный ответ агента (ровно это и случилось на eval-прогоне,
         * когда модель забыла одну закрывающую скобку).
         */
        Message.Assistant(content = stripToolCallMarkup(rawText), metaInfo = ResponseMetaInfo.Empty)
    }
}

/**
 * Берём всё между тегами, не требуя, чтобы содержимое было валидным JSON — почин отдан
 * [repairJson]. Закрывающий тег необязателен: модель его периодически не дописывает.
 *
 * Блоков может быть несколько: модель иногда планирует сразу несколько инструментов, и Koog
 * это штатно поддерживает (несколько [MessagePart.Tool.Call] в одном ответе).
 */
private fun extractToolCallPayloads(rawText: String, toolNames: List<String>): List<String> {
    val payloads = mutableListOf<String>()
    var searchFrom = 0

    while (true) {
        val openIndex = rawText.indexOf(TOOL_CALL_OPEN, searchFrom)
        if (openIndex < 0) break

        val contentStart = openIndex + TOOL_CALL_OPEN.length
        val closeIndex = rawText.indexOf(TOOL_CALL_CLOSE, contentStart)
        val contentEnd = if (closeIndex >= 0) closeIndex else rawText.length

        /*
         * Из содержимого вырезаем любую теговую разметку: закрывающий тег модель пишет с
         * опечатками (`<tool_call|>`), выдумывает чужое имя (`</args>`) или роняет до одного `>` —
         * все три формы реальные. Тогда точное `</tool_call>` не находится, мусорный хвост уезжает
         * внутрь payload и ломает разбор: угловые скобки repairJson выбросит, а буквы `/args`
         * останутся и сделают JSON невалидным.
         */
        stripCodeFences(
            rawText.substring(contentStart, contentEnd)
                .replace(TOOL_CALL_TAG_REGEX, "")
                .replace(TAG_REMNANT_REGEX, "")
        )
            .takeIf { it.isNotBlank() }
            ?.let { payloads += it }

        searchFrom = if (closeIndex >= 0) closeIndex + TOOL_CALL_CLOSE.length else rawText.length
    }
    if (payloads.isNotEmpty()) return payloads

    /*
     * Модель иногда теряет открывающий тег и выдаёт голый JSON. Он приходит в двух видах, и оба
     * взяты из живых прогонов:
     *
     *   - вместо всего ответа: `{"tool": "searchKnowledge", "query": "..."}<tool_call|>`;
     *   - ПОСЛЕ обычного текста: «...я могу выполнить поиск в интернете.

{"tool": "webSearch",
     *     "args": {"query": "фунгицид для томата купить"}</args>».
     *
     * Раньше проверялось `startsWith("{")`, поэтому второй случай не распознавался вовсе: агент
     * останавливался, webSearch не выполнялся, а сырой JSON уезжал пользователю в конце ответа.
     * Ищем начало вызова где угодно в тексте, а хвостовой псевдо-тег снимаем отдельно — репейр
     * JSON его не осилит, там остаются буквы.
     */
    val withoutMarkup = stripCodeFences(rawText.replace(TOOL_CALL_TAG_REGEX, "").trim())
    val start = BARE_TOOL_CALL_REGEX.find(withoutMarkup)?.range?.first
        ?: nameOutsideJsonIndex(withoutMarkup, toolNames)
        ?: return emptyList()

    return listOf(withoutMarkup.substring(start).replace(TAG_REMNANT_REGEX, "").trim())
}

/**
 * Где в тексте начинается вызов, у которого имя инструмента вынесено ЗА пределы JSON.
 *
 * Дословная выдача POCO F3, конец связного ответа про чёрную ножку:
 *
 *     Для получения актуальной информации ... я проведу поиск в интернете.
 *
 *     webSearch{query: "фунгицид для томата купить"}</call>
 *
 * [BARE_TOOL_CALL_REGEX] такое не находит — там нет `{"tool"`, — и весь ответ вместе с сырым
 * вызовом уезжал пользователю. Опознаём по списку реальных инструментов, а не по форме «слово плюс
 * скобка»: последняя встречается и в обычном тексте.
 */
private fun nameOutsideJsonIndex(text: String, toolNames: List<String>): Int? = toolNames
    .mapNotNull { name ->
        /*
         * За именем — либо `{` (аргументы объектом), либо сразу пара `ключ=`/`ключ:` без всяких
         * скобок: `searchKnowledge,query: "крапчатость листьев томат лечение"`. Вторая форма
         * приходила без тега <tool_call> вовсе, и весь сырой вызов уезжал пользователю.
         */
        Regex("""\b${Regex.escape(name)}\s*,?\s*(?:\{|[A-Za-z_][A-Za-z0-9_]*\s*[:=])""")
            .find(text)?.range?.first
    }
    .minOrNull()

private fun stripCodeFences(text: String): String {
    var result = text.trim()
    if (result.startsWith("```")) {
        result = result.removePrefix("```")
        val firstNewline = result.indexOf('\n')
        // Отрезаем языковой тег (```json), но только если это действительно тег, а не сам JSON.
        if (firstNewline >= 0 && !result.substring(0, firstNewline).contains('{')) {
            result = result.substring(firstNewline + 1)
        }
    }
    return result.removeSuffix("```").trim()
}

/**
 * Чинит типовой брак 2B-модели: недописанные закрывающие скобки/кавычку, висящую запятую и
 * обломки тега, прилипшие к JSON. Это не универсальный JSON-репейр, а ровно те дефекты, которые
 * реально встречаются в выдаче (см. docs/function-calling.md) — всё остальное честно уйдёт в
 * ошибку парсинга.
 */
private fun repairJson(json: String): String {
    val source = json.trim()
    val repaired = StringBuilder(source.length)
    val closers = ArrayDeque<Char>()
    var inString = false
    var escaped = false

    var index = 0
    while (index < source.length) {
        val char = source[index]
        var skip = false
        var emit = char

        /*
         * Псевдо-тег выбрасывается ЦЕЛИКОМ, от `<` до ближайшего `>`, а не по одному символу.
         *
         * Дословная выдача POCO F3: `{"tool": ..., "args": {"query": "..."}</args:}>`. Здесь мусор
         * содержит `}`, и посимвольная чистка оставляла его — эта скобка закрывала внешний объект
         * не там, где надо, а буквы `/args:` доезжали до парсера и делали JSON невалидным.
         * TAG_REMNANT_REGEX такую форму тоже не ловит: у неё внутри двоеточие и скобка.
         *
         * Обоснование то же, что и раньше: вне строки `<` и `>` в JSON не встречаются вовсе,
         * значит всё между ними — обломок разметки. Внутри строки не трогаем, запрос вида
         * "температура > 25" цел. Если закрывающего `>` нет, выбрасываем один символ, как прежде,
         * чтобы не съесть остаток вызова.
         */
        if (!inString && !escaped && char == '<') {
            val closeIndex = source.indexOf('>', index + 1)
            index = if (closeIndex >= 0) closeIndex + 1 else index + 1
            continue
        }

        when {
            escaped -> escaped = false
            inString && char == '\\' -> escaped = true
            char == '"' -> inString = !inString
            inString -> Unit
            char == '{' -> closers.addLast('}')
            char == '[' -> closers.addLast(']')
            // Непарная закрывающая скобка — мусор, выбрасываем: модель дописывает лишнюю
            // при перечислении нескольких вызовов подряд.
            char == '}' || char == ']' -> skip = closers.removeLastOrNull() == null
            /*
             * Разделитель между вызовами. Запятая — штатная форма, но модель ставит и вертикальную
             * черту: `{"tool": "searchKnowledge", ...}|{"tool": "webSearch", ...}` — дословная
             * выдача POCO F3. Вне строки `|` в JSON не встречается вовсе, так что читать его как
             * разделитель безопасно; внутри строки он уцелеет.
             *
             * Тут же снимается висящая запятая — перед закрывающей скобкой либо в конце обрыва.
             */
            char == ',' || char == '|' -> {
                emit = ','
                skip = nextMeaningfulChar(source, index + 1)?.let { it == '}' || it == ']' } ?: true
            }
            /*
             * Одинокий `>` без открывающего `<` — тоже реальная выдача:
             * `<tool_call>{"tool": ..., "args": {...}>`. Закрывающий тег выродился в один символ,
             * TOOL_CALL_TAG_REGEX его не ловит (там нет имени тега), и он доезжал до парсера,
             * превращая починенный объект в `{...}>}`.
             */
            char == '>' -> skip = true
        }
        if (!skip) repaired.append(emit)
        index++
    }

    if (inString) repaired.append('"')
    while (closers.isNotEmpty()) repaired.append(closers.removeLast())
    return repaired.toString()
}

private fun nextMeaningfulChar(source: String, fromIndex: Int): Char? {
    for (index in fromIndex until source.length) {
        if (!source[index].isWhitespace()) return source[index]
    }
    return null
}

/*
 * Убираем разметку регуляркой, а не двумя точными литералами: модель пишет тег с опечатками
 * (`<tool_call|>`), и такой хвост иначе уезжал пользователю в тексте ответа.
 */
private fun stripToolCallMarkup(text: String): String =
    text.replace(TOOL_CALL_TAG_REGEX, "").trim()

/**
 * Один блок может содержать как один вызов, так и несколько через запятую — модель на eval-прогоне
 * выдавала `{...}, {...}, {...}` внутри одного тега (см. docs/function-calling.md). Поэтому сначала
 * пробуем разобрать как есть, а если не вышло — как элементы массива.
 */
/**
 * Возвращает имя инструмента внутрь JSON, если модель вынесла его наружу.
 *
 *     webSearch{query: "фунгицид купить"}     ->  {"tool": "webSearch", "args": {query: "..."}}
 *     searchKnowledge,{"query": "фитофтороз"} ->  {"tool": "searchKnowledge", "args": {...}}
 *
 * Обе формы — дословная выдача POCO F3. Сверяемся со списком реальных инструментов: без него
 * пришлось бы считать вызовом любое слово перед `{`, а такое встречается и в обычном тексте.
 * Незакавыченный ключ (`query:` вместо `"query":`) разбирается сам — у [TOOL_CALL_JSON] включён
 * isLenient.
 */
/**
 * Пара `ключ="значение"` вне всякого JSON — см. [liftNameIntoJson].
 *
 * Разделитель и `=`, и `:`: модель пишет обоими, и обе формы приходили живьём —
 * `searchKnowledge,query="..."` и `searchKnowledge,query: "..."`.
 */
private val BARE_ARGUMENT_REGEX =
    Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*[:=]\s*(?:"([^"]*)"|'([^']*)'|([^,\s>]+))""")

private fun liftNameIntoJson(payload: String, toolNames: List<String>): String {
    val trimmed = payload.trim()
    val name = toolNames.firstOrNull { trimmed.startsWith(it) } ?: return payload
    val rest = trimmed.removePrefix(name).trimStart().removePrefix(",").trimStart()
    if (rest.startsWith("{")) return """{"tool": "$name", "args": $rest}"""

    /*
     * Восьмая форма: аргументы без скобок вообще, парами `ключ="значение"`, и закрыто как XML.
     * Дословная выдача eval-прогона:
     *
     *     <tool_call>searchKnowledge,query="крапчатость листьев томат лечение"/>
     *
     * JSON тут нет ни в каком виде, чинить скобками нечего — собираем объект из пар сами.
     */
    val args = BARE_ARGUMENT_REGEX.findAll(rest.removeSuffix("/>").removeSuffix(">"))
        .map { match -> """"${match.groupValues[1]}": "${match.groupValues[2].trim()}"""" }
        .toList()
    if (args.isEmpty()) return payload

    return """{"tool": "$name", "args": {${args.joinToString(", ")}}}"""
}

private fun parseToolCalls(payload: String, toolNames: List<String>): List<MessagePart.Tool.Call> {
    val repaired = repairJson(liftNameIntoJson(payload, toolNames))

    when (val element = runCatching { TOOL_CALL_JSON.parseToJsonElement(repaired) }.getOrNull()) {
        is JsonObject -> return listOfNotNull(toToolCall(element))
        is JsonArray -> return element.mapNotNull { item -> (item as? JsonObject)?.let(::toToolCall) }
        else -> Unit
    }

    val asArray = runCatching { TOOL_CALL_JSON.parseToJsonElement("[$repaired]") }.getOrNull() as? JsonArray
    if (asArray != null) return asArray.mapNotNull { item -> (item as? JsonObject)?.let(::toToolCall) }

    /*
     * Последняя попытка: разобрать объекты по одному.
     *
     * Разбор JSON — всё или ничего, и один битый объект уносил с собой всю пачку. Дословная выдача
     * POCO F3 на вопросе про крапчатость (третий объект оборван на полуслове, генерация упёрлась в
     * потолок токенов):
     *
     *     {"tool": "searchKnowledge", "args": {"query": "крапчасть листьев томата"}},
     *     {"tool": "webSearch", "args": {"query": "фунгицид для томата купить"}},
     *     {"tool_call": "calculateDose", "args": {"areaValue":
     *
     * Первые два вызова исправны, но не выполнялся ни один: агент отдавал пользователю сырой JSON
     * вместо ответа. Теперь целые объекты выполняются, битый отбрасывается.
     */
    val oneByOne = splitTopLevelObjects(repaired).mapNotNull { chunk ->
        val element = runCatching { TOOL_CALL_JSON.parseToJsonElement(repairJson(chunk)) }.getOrNull()
        (element as? JsonObject)?.let(::toToolCall)
    }
    if (oneByOne.isNotEmpty()) return oneByOne

    return fanOutExtraArgumentSets(repaired)
}

/**
 * Начало вызова: `{"tool": "имя", "args":`. Кавычки, `tool_call` и `tool_name` вместо `tool`
 * допускаются — все три вольности модель себе позволяет, и все три встречались живьём.
 */
private val CALL_HEADER_REGEX =
    Regex("""^\s*\{\s*"?tool(?:_call|_name)?"?\s*:\s*"?([A-Za-z_][A-Za-z0-9_]*)"?\s*,\s*"?args"?\s*:\s*""")

/**
 * Разбирает вызов, к которому модель дописала лишние наборы аргументов вместо новых вызовов.
 *
 * Дословная выдача POCO F3 на eval-вопросе [8] («какой из четырёх препаратов выбрать»), и это не
 * случайность: при жадном декодировании форма воспроизводится на этом вопросе стабильно.
 *
 *     {"tool": "webSearch", "args": {"query": "Карбіон купить"},
 *                                   {"query": "Ревус Топ купить"},
 *                                   {"query": "Вальтер купить"}}
 *
 * После первого набора идут объекты там, где обязан быть ключ, — это не JSON, и починить его
 * скобками нельзя. Но намерение однозначно: тот же инструмент, несколько наборов аргументов.
 * Разворачиваем в отдельные вызовы; лишние отсечёт [MAX_TOOL_CALLS_PER_RESPONSE].
 */
private fun fanOutExtraArgumentSets(repaired: String): List<MessagePart.Tool.Call> {
    val header = CALL_HEADER_REGEX.find(repaired) ?: return emptyList()
    val toolName = header.groupValues[1]

    return splitTopLevelObjects(repaired.substring(header.range.last + 1)).mapNotNull { chunk ->
        val element = runCatching { TOOL_CALL_JSON.parseToJsonElement(repairJson(chunk)) }.getOrNull()
        (element as? JsonObject)?.let { MessagePart.Tool.Call(tool = toolName, args = it) }
    }
}

/**
 * Режет строку на объекты верхнего уровня по балансу фигурных скобок, не заглядывая внутрь строк.
 * Оборванный хвост тоже возвращается — вдруг [repairJson] его починит; если нет, он просто не
 * разберётся и выпадет.
 */
private fun splitTopLevelObjects(source: String): List<String> {
    val objects = mutableListOf<String>()
    var depth = 0
    var start = -1
    var inString = false
    var escaped = false

    for (index in source.indices) {
        val char = source[index]
        when {
            escaped -> escaped = false
            inString && char == '\\' -> escaped = true
            char == '"' -> inString = !inString
            inString -> Unit
            char == '{' -> {
                if (depth == 0) start = index
                depth++
            }
            char == '}' -> {
                depth--
                if (depth == 0 && start >= 0) {
                    objects += source.substring(start, index + 1)
                    start = -1
                }
            }
        }
    }
    if (depth > 0 && start >= 0) objects += source.substring(start)

    return objects
}

/**
 * Под каким ключом лежит имя инструмента. Штатный — `tool`, но в пакетном вызове модель с третьего
 * объекта сбивается на `tool_call`, то есть на имя обёртывающего тега. Дословная выдача POCO F3 на
 * eval-вопросе [8] («какой из препаратов выбрать», четыре webSearch подряд):
 *
 *     {"tool": "webSearch", "args": {"query":"Карбіон купить"}},
 *     {"tool": "webSearch", "args": {"query":"Ревус Топ купить"}},
 *     {"tool_call": "webSearch", "args": {"query":"Вальтер купить"}},
 *     {"tool_call": "webSearch", "args": {"query":"Курзат Р купить"}}
 *
 * Два последних вызова молча пропадали. Агент не получал их результатов, повторял те же запросы и
 * упирался в maxIterations — вопрос падал с AIAgentMaxNumberOfIterationsReachedException, дважды
 * подряд. Симптом выглядел как нехватка бюджета шагов, причина была в разборе.
 */
/*
 * Седьмая форма, найденная прогоном самого приложения, а не тестов: `{"tool_name": ...}`.
 *
 *     {"tool_name": "searchKnowledge", "args": {"query": "TYLCV treatment"}}
 *
 * Разбор её не узнавал, и сырой JSON уезжал на экран как ответ пользователю. Ни один тест этого не
 * ловил: в eval-наборе такой формы не встречалось, а живьём она вылезла на первом же вопросе,
 * заданном руками через UI.
 */
private val TOOL_NAME_KEYS = listOf("tool", "tool_call", "tool_name")

private fun toToolCall(element: JsonObject): MessagePart.Tool.Call? {
    val toolName = TOOL_NAME_KEYS.firstNotNullOfOrNull { key ->
        (element[key] as? JsonPrimitive)?.contentOrNull
    } ?: return null

    /*
     * Штатная форма — аргументы во вложенном "args". Но модель их периодически кладёт на верхний
     * уровень: `{"tool": "searchKnowledge", "query": "..."}` (реальная выдача). Раньше в таком
     * случае инструмент вызывался вообще без аргументов, то есть заведомо впустую.
     */
    val args = element["args"] as? JsonObject
        ?: JsonObject(element.filterKeys { it !in TOOL_NAME_KEYS })

    return MessagePart.Tool.Call(tool = toolName, args = args)
}
