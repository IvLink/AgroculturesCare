package link.agroculturescare.agent

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import link.agroculturescare.agent.llm.continuationDelta
import link.agroculturescare.agent.llm.parseAssistantMessage
import link.agroculturescare.agent.llm.trimHistory
import link.agroculturescare.agent.llm.MAX_TOOL_RESULT_CHARS
import link.agroculturescare.agent.llm.KNOWLEDGE_RESULT_CHARS
import link.agroculturescare.agent.llm.MEASURED_HEADER_CHARS
import link.agroculturescare.agent.llm.WEB_RESULT_CHARS
import link.agroculturescare.agent.llm.announcedButNotCalled
import link.agroculturescare.agent.llm.historyBudgetChars
import link.agroculturescare.agent.llm.truncate

private fun toolCallOf(rawText: String): MessagePart.Tool.Call? =
    parseAssistantMessage(rawText, maxCalls = Int.MAX_VALUE).parts.filterIsInstance<MessagePart.Tool.Call>().firstOrNull()

private fun textOf(rawText: String): String =
    parseAssistantMessage(rawText).parts.filterIsInstance<MessagePart.Text>().joinToString("") { it.text }

class ToolCallParsingTest {

    @Test
    fun parsesWellFormedToolCall() {
        val call = toolCallOf("""<tool_call>{"tool": "searchKnowledge", "args": {"query": "фитофтороз"}}</tool_call>""")

        assertEquals("searchKnowledge", call?.tool)
        assertTrue(call?.args?.contains("фитофтороз") == true, "Ожидали аргументы в вызове, получили: ${call?.args}")
    }

    /**
     * Реальная выдача Gemma 4 E2B с eval-прогона: пропущена закрывающая скобка внешнего объекта.
     * До почина это молча превращалось в «обычный текстовый ответ» — инструмент не вызывался,
     * а сырая разметка уходила пользователю как ответ агента.
     */
    @Test
    fun repairsMissingClosingBraceFromRealModelOutput() {
        val call = toolCallOf(
            """<tool_call>{"tool": "searchKnowledge", "args": {"query": "фитофтороз томата"}</tool_call>"""
        )

        assertEquals("searchKnowledge", call?.tool)
        assertTrue(call?.args?.contains("фитофтороз томата") == true, "Получили: ${call?.args}")
    }

    @Test
    fun repairsMissingClosingTag() {
        val call = toolCallOf("""<tool_call>{"tool": "webSearch", "args": {"query": "фунгицид купить"}}""")

        assertEquals("webSearch", call?.tool)
    }

    @Test
    fun repairsTrailingComma() {
        val call = toolCallOf("""<tool_call>{"tool": "webSearch", "args": {"query": "фунгицид"},}</tool_call>""")

        assertEquals("webSearch", call?.tool)
    }

    @Test
    fun repairsUnterminatedString() {
        val call = toolCallOf("""<tool_call>{"tool": "searchKnowledge", "args": {"query": "фитофтороз</tool_call>""")

        assertEquals("searchKnowledge", call?.tool)
    }

    @Test
    fun parsesToolCallWrappedInMarkdownFence() {
        val call = toolCallOf(
            "<tool_call>```json\n{\"tool\": \"calculateDose\", \"args\": {\"area_value\": 10}}\n```</tool_call>"
        )

        assertEquals("calculateDose", call?.tool)
    }

    @Test
    fun keepsBracesInsideStringsIntact() {
        val call = toolCallOf("""<tool_call>{"tool": "webSearch", "args": {"query": "препарат {акция}"}}</tool_call>""")

        assertEquals("webSearch", call?.tool)
        assertTrue(call?.args?.contains("{акция}") == true, "Ожидали скобки внутри строки нетронутыми: ${call?.args}")
    }

    @Test
    fun treatsPlainAnswerAsText() {
        val answer = "Возбудитель фитофтороза — гриб Phytophthora infestans."

        assertEquals(null, toolCallOf(answer))
        assertEquals(answer, textOf(answer))
    }

    /**
     * Если починить вызов не удалось, пользователь не должен увидеть сырые теги в ответе.
     */
    @Test
    fun stripsMarkupWhenToolCallCannotBeParsed() {
        val text = textOf("<tool_call>это вообще не json</tool_call>")

        assertTrue(!text.contains("<tool_call>"), "Ожидали ответ без разметки, получили: $text")
        assertTrue(!text.contains("</tool_call>"), "Ожидали ответ без разметки, получили: $text")
        assertEquals("это вообще не json", text)
    }
}

private fun user(text: String) = Message.User(content = text, metaInfo = RequestMetaInfo.Empty)
private fun assistant(text: String) = Message.Assistant(content = text, metaInfo = ResponseMetaInfo.Empty)
private fun system(text: String) = Message.System(content = text, metaInfo = RequestMetaInfo.Empty)
private fun toolResult(tool: String, output: String) = Message.User(
    part = MessagePart.Tool.Result(tool = tool, output = output),
    metaInfo = RequestMetaInfo.Empty
)

/**
 * Логика переиспользования сессии движка: именно она превращает 10-17 минут на вопрос
 * в короткие дошагивания (см. docs/function-calling.md).
 */
class ContinuationDeltaTest {

    @Test
    fun requiresFullRenderOnFirstCall() {
        val delta = continuationDelta(
            fedMessages = emptyList(),
            promptMessages = listOf(system("s"), user("вопрос"))
        )

        assertEquals(null, delta, "Первый вызов должен идти полным рендером")
    }

    @Test
    fun sendsOnlyToolResultOnContinuation() {
        val fed = listOf(system("s"), user("вопрос"))
        val prompt = fed + assistant("<tool_call>...") + toolResult("searchKnowledge", "найдено")

        val delta = continuationDelta(fed, prompt)

        assertEquals(1, delta?.size, "Ожидали в дельте только результат инструмента: $delta")
        assertTrue(delta?.single() is Message.User)
    }

    /**
     * Свой предыдущий ответ модель уже сгенерировала — он в KV-cache сессии, повторная отправка
     * продублировала бы его в контексте.
     */
    @Test
    fun dropsOwnAssistantMessagesFromDelta() {
        val fed = listOf(system("s"), user("вопрос"))
        val prompt = fed + assistant("мой прошлый ход")

        assertEquals(null, continuationDelta(fed, prompt), "Из одних ассистентских сообщений слать нечего")
    }

    @Test
    fun fallsBackToFullRenderWhenHistoryDiverged() {
        val fed = listOf(system("s"), user("первый вопрос"))
        val prompt = listOf(system("s"), user("ДРУГОЙ вопрос"), toolResult("searchKnowledge", "x"))

        assertEquals(null, continuationDelta(fed, prompt), "Разошедшуюся историю продолжать нельзя")
    }

    @Test
    fun fallsBackToFullRenderOnNewShorterRun() {
        val fed = listOf(system("s"), user("вопрос"), assistant("ответ"), toolResult("t", "r"))
        val prompt = listOf(system("s"), user("новый вопрос"))

        assertEquals(null, continuationDelta(fed, prompt))
    }
}

private fun toolCallsOf(rawText: String): List<MessagePart.Tool.Call> =
    parseAssistantMessage(rawText, maxCalls = Int.MAX_VALUE).parts.filterIsInstance<MessagePart.Tool.Call>()

/**
 * Разбор с известным списком инструментов. Нужен там, где имя инструмента вынесено за пределы
 * JSON: отличить `webSearch{...}` от обычного слова перед скобкой можно только по списку.
 */
private fun toolCallsOf(rawText: String, toolNames: List<String>): List<MessagePart.Tool.Call> =
    parseAssistantMessage(rawText, toolNames, maxCalls = Int.MAX_VALUE)
        .parts.filterIsInstance<MessagePart.Tool.Call>()

private val REAL_TOOL_NAMES = listOf("searchKnowledge", "webSearch", "calculateDose")

/**
 * Koog штатно поддерживает несколько tool call'ов в одном ответе. Модель этим пользуется, а
 * парсер раньше брал только первый — на eval-прогоне это превращало весь ответ в мусор.
 */
class MultipleToolCallsTest {

    /** Ровно то, что выдала Gemma на вопросе «крапчатость листьев, чем лечить, что по стоимости?». */
    @Test
    fun parsesSeveralCallsListedInOneBlockWithStrayBrace() {
        val calls = toolCallsOf(
            """<tool_call>{"tool": "searchKnowledge", "args": {"query": "томат крапчатость листьев"}}, """ +
                """{"tool": "webSearch", "args": {"query": "лекарство от крапчатости томата цена"}}, """ +
                """{"tool": "calculateDose", "args": {}}}"""
        )

        assertEquals(
            listOf("searchKnowledge", "webSearch", "calculateDose"),
            calls.map { it.tool },
            "Разбор обязан понять весь пакет; сколько из него ИСПОЛНИТЬ — отдельный вопрос"
        )
    }

    /**
     * Дословная выдача POCO F3 на вопросе про чёрную ножку: два корректных вызова, но разделены
     * вертикальной чертой вместо запятой. Оба объекта валидны сами по себе, ломал разбор только
     * `|`: JSON с ним не парсится ни как объект, ни как элементы массива, и агент вместо двух
     * инструментов отдавал пользователю сырую строку.
     */
    @Test
    fun parsesTwoCallsSeparatedByAPipe() {
        val calls = toolCallsOf(
            """<tool_call>{"tool": "searchKnowledge", "args": {"query": "черная ножка томата"}}|""" +
                """{"tool": "webSearch", "args": {"query": "фунгицид черная ножка томата купить"}}</tool_call>"""
        )

        assertEquals(listOf("searchKnowledge", "webSearch"), calls.map { it.tool })
        assertTrue(calls.first().args.contains("черная ножка томата"), "Получили: ${calls.first().args}")
    }

    /** Вертикальная черта ВНУТРИ строки — часть аргумента, трогать её нельзя. */
    @Test
    fun keepsPipeInsideStringArguments() {
        val call = toolCallsOf("""<tool_call>{"tool": "webSearch", "args": {"query": "томат | фунгицид"}}</tool_call>""").single()

        assertTrue(call.args.contains("томат | фунгицид"), "Получили: ${call.args}")
    }

    /**
     * В пакетном вызове модель с третьего объекта сбивается с ключа "tool" на "tool_call" — имя
     * обёртывающего тега. Дословная выдача POCO F3 на eval-вопросе про выбор из четырёх препаратов.
     *
     * Здесь чужой ключ стоит ПЕРВЫМ, и это не искусственность, а единственная форма, в которой
     * дефект виден: исполняется максимум [MAX_TOOL_CALLS_PER_RESPONSE] вызова, поэтому объект,
     * оказавшийся третьим, всё равно не дошёл бы до инструмента. А первый — теряется целиком.
     */
    @Test
    fun parsesCallWhoseKeyIsTheTagNameInstead() {
        val calls = toolCallsOf(
            """<tool_call>{"tool_call": "webSearch", "args": {"query":"Вальтер купить"}},""" +
                """{"tool": "searchKnowledge", "args": {"query":"фитофтороз"}}</tool_call>"""
        )

        assertEquals(listOf("webSearch", "searchKnowledge"), calls.map { it.tool })
        assertTrue(calls.first().args.contains("Вальтер купить"), "Получили: ${calls.first().args}")
    }

    /**
     * Тот же чужой ключ, но аргументы на верхнем уровне — тогда "tool_call" обязан выпасть из них
     * так же, как выпадает "tool", иначе имя инструмента уедет в запрос.
     */
    @Test
    fun doesNotLeakTheTagNameKeyIntoTopLevelArguments() {
        val call = toolCallsOf("""<tool_call>{"tool_call": "searchKnowledge", "query": "антракноз"}</tool_call>""").single()

        assertEquals("searchKnowledge", call.tool)
        assertTrue(call.args.contains("антракноз"), "Получили: ${call.args}")
        assertTrue(!call.args.contains("searchKnowledge"), "Имя инструмента просочилось в аргументы: ${call.args}")
    }

    @Test
    fun parsesSeveralSeparateToolCallBlocks() {
        val calls = toolCallsOf(
            """<tool_call>{"tool": "searchKnowledge", "args": {"query": "фитофтороз"}}</tool_call>""" +
                """ и ещё """ +
                """<tool_call>{"tool": "webSearch", "args": {"query": "фунгицид купить"}}</tool_call>"""
        )

        assertEquals(listOf("searchKnowledge", "webSearch"), calls.map { it.tool })
    }

    @Test
    fun parsesJsonArrayOfCalls() {
        val calls = toolCallsOf(
            """<tool_call>[{"tool": "searchKnowledge", "args": {"query": "a"}}, """ +
                """{"tool": "calculateDose", "args": {"area_value": 10}}]</tool_call>"""
        )

        assertEquals(listOf("searchKnowledge", "calculateDose"), calls.map { it.tool })
    }

    @Test
    fun singleCallStillProducesExactlyOneCall() {
        val calls = toolCallsOf("""<tool_call>{"tool": "webSearch", "args": {"query": "фунгицид"}}</tool_call>""")

        assertEquals(1, calls.size)
    }

    @Test
    fun dropsUnparsableEntriesButKeepsValidOnes() {
        val calls = toolCallsOf(
            """<tool_call>{"tool": "searchKnowledge", "args": {"query": "a"}}, {"нет": "имени"}</tool_call>"""
        )

        assertEquals(listOf("searchKnowledge"), calls.map { it.tool })
    }
}

/**
 * Контекст модели — 4096 токенов (замерено ошибкой INVALID_ARGUMENT на eval-прогоне), поэтому
 * вклад одного результата инструмента ограничен.
 */
class ToolCallPolicyTest {

    /*
     * Исполняем ОДИН вызов за ход, даже когда модель просит несколько. Это не экономия окна:
     * товарный запрос нельзя составлять до того, как справочник скажет, что за болезнь и кто её
     * переносчик. В логе живого прогона searchKnowledge и webSearch стояли с разницей 0.15 с — то
     * есть веб-запрос составлялся вслепую.
     */
    @Test
    fun executesOnlyTheFirstCallOfABatch() {
        val message = parseAssistantMessage(
            """<tool_call>{"tool": "searchKnowledge", "args": {"query": "вершинная гниль"}}, """ +
                """{"tool": "webSearch", "args": {"query": "фунгицид вершинная гниль купить"}}</tool_call>""",
            REAL_TOOL_NAMES
        )

        val calls = message.parts.filterIsInstance<MessagePart.Tool.Call>()
        assertEquals(listOf("searchKnowledge"), calls.map { it.tool })
    }
}

class HistoryBudgetTest {

    /*
     * Живой сбой (eval [5]): модель за один ход просит searchKnowledge и webSearch, оба результата
     * не помещаются рядом с шапкой, клиент делает ре-рендер и ужимает результат поиска до 250
     * символов — то есть выбрасывает найденные меры борьбы. Причина была в арифметике: шапка
     * считалась по цене русского текста (2.0 симв/токен) вместо своей (2.6+), и её вклад
     * завышался почти вдвое.
     */
    @Test
    fun leavesRoomForTwoToolResultsBesideTheRealHeader() {
        val budget = historyBudgetChars(headerChars = MEASURED_HEADER_CHARS)

        assertTrue(
            budget >= KNOWLEDGE_RESULT_CHARS + WEB_RESULT_CHARS,
            "Поиску и вебу вместе обязано хватить места, а бюджет всего $budget"
        )
    }

    @Test
    fun neverGoesNegativeOnAnAbsurdlyLongHeader() {
        assertEquals(0, historyBudgetChars(headerChars = 1_000_000))
    }
}

class ToolResultTruncationTest {

    @Test
    fun keepsShortResultIntact() {
        val short = "Возбудитель — Phytophthora infestans"

        assertEquals(short, truncate(short))
    }

    @Test
    fun cutsLongResultAndMarksIt() {
        val long = "я".repeat(5000)

        val result = truncate(long)

        assertTrue(
            result.length < MAX_TOOL_RESULT_CHARS + 100,
            "Ожидали обрезку по бюджету, получили ${result.length} символов"
        )
        assertTrue(result.contains("обрезано"), "Обрезка должна быть видна модели: $result")
    }

    @Test
    fun keepsBeginningOfResult() {
        val long = "ВАЖНОЕ В НАЧАЛЕ" + "х".repeat(5000)

        assertTrue(truncate(long).startsWith("ВАЖНОЕ В НАЧАЛЕ"))
    }
}

/**
 * Вытеснение старого контекста: окно модели 4096 токенов, и без этого сессия упирается в
 * `FAILED_PRECONDITION: Prefill input length exceeds available state` (замерено на eval-прогоне).
 */
/**
 * Обрезка истории под окно контекста. Возвращает уже отрисованные строки: решение «что оставить» и
 * решение «насколько подробно» здесь одно и то же.
 */
class TrimHistoryTest {

    @Test
    fun keepsEverythingWhenBudgetIsEnough() {
        val messages = listOf(user("вопрос"), toolResult("searchKnowledge", "результат"))

        val trimmed = trimHistory(messages, budgetChars = 10_000)

        assertEquals(2, trimmed.size)
        assertTrue(trimmed[1].contains("результат"), "Получили: ${trimmed[1]}")
    }

    @Test
    fun alwaysKeepsUserQuestionEvenWithTinyBudget() {
        val messages = listOf(user("исходный вопрос"), toolResult("searchKnowledge", "х".repeat(5000)))

        val trimmed = trimHistory(messages, budgetChars = 50)

        assertEquals(1, trimmed.size, "Вопрос должен остаться даже когда всё остальное не влезло")
        assertTrue(trimmed.single().contains("исходный вопрос"))
    }

    /**
     * Главное свойство: при нехватке бюджета старый результат УЖИМАЕТСЯ, а не исчезает.
     *
     * Именно исчезновение зацикливало агента — модель переставала видеть, что запрос уже
     * выполнялся, и повторяла его, пока не кончались итерации (eval-вопрос [8]).
     */
    @Test
    fun compactsTheOldResultInsteadOfDroppingIt() {
        val messages = listOf(
            user("вопрос"),
            toolResult("searchKnowledge", "СТАРОЕ " + "х".repeat(1000)),
            toolResult("webSearch", "СВЕЖЕЕ " + "y".repeat(1000))
        )

        val trimmed = trimHistory(messages, budgetChars = 1500)

        assertEquals(3, trimmed.size, "Старый результат должен уцелеть в ужатом виде: $trimmed")
        assertTrue(trimmed[1].contains("СТАРОЕ"), "Получили: ${trimmed[1]}")
        assertTrue(trimmed[1].contains("обрезано"), "Старый результат обязан быть ужат: ${trimmed[1]}")
        assertTrue(
            trimmed[1].length < trimmed[2].length,
            "Ужатый старый должен быть короче полного свежего: ${trimmed[1].length} против ${trimmed[2].length}"
        )
        assertTrue(trimmed[2].contains("СВЕЖЕЕ"), "Свежий результат обязан остаться полным")
    }

    /** Если не влезает даже ужатым — отбрасываем его и всё, что старше. */
    @Test
    fun dropsWhatDoesNotFitEvenCompacted() {
        val messages = listOf(
            user("вопрос"),
            toolResult("searchKnowledge", "СТАРОЕ " + "х".repeat(1000)),
            toolResult("webSearch", "СВЕЖЕЕ " + "y".repeat(1000))
        )

        val trimmed = trimHistory(messages, budgetChars = 1100)

        assertEquals(2, trimmed.size, "Получили: $trimmed")
        assertTrue(trimmed[1].contains("СВЕЖЕЕ"), "Ожидали, что уцелеет свежий результат")
    }

    /** Ужимать нечего у обычного текста — такое сообщение либо влезает целиком, либо отбрасывается. */
    @Test
    fun doesNotPretendToCompactPlainText() {
        val messages = listOf(
            user("вопрос"),
            assistant("рассуждение ассистента " + "з".repeat(2000)),
            toolResult("webSearch", "СВЕЖЕЕ")
        )

        val trimmed = trimHistory(messages, budgetChars = 300)

        assertEquals(2, trimmed.size, "Получили: $trimmed")
        assertTrue(trimmed[1].contains("СВЕЖЕЕ"))
    }

    @Test
    fun handlesEmptyHistory() {
        assertEquals(emptyList(), trimHistory(emptyList(), budgetChars = 1000))
    }
}

/**
 * Форматы, которые модель реально выдаёт, когда сбивается с предписанного шаблона.
 * Все случаи взяты из живых прогонов, а не придуманы.
 */
class MalformedToolCallShapesTest {

    /**
     * Ключ `tool_name` вместо `tool`. Найдено не тестом, а прогоном самого приложения: вопрос был
     * задан руками через UI, и на экран вместо ответа приехал сырой JSON.
     *
     *     {"tool_name": "searchKnowledge", "args": {"query": "TYLCV treatment"}}
     *
     * Показательно, почему это прошло мимо всей проверки: eval-набор такой формы не содержит, а
     * host-тесты проверяют формы, которые мы УЖЕ видели. Новая вылезла на первом же живом вопросе.
     */
    @Test
    fun parsesCallWhoseNameSitsUnderToolNameKey() {
        val calls = toolCallsOf("""{"tool_name": "searchKnowledge", "args": {"query": "TYLCV treatment"}}""")

        assertEquals(listOf("searchKnowledge"), calls.map { it.tool })
        assertTrue(calls[0].args.contains("TYLCV"), "Получили: ${calls[0].args}")
    }

    /** Та же форма без открывающего тега и с лишними наборами аргументов — путь через fanOut. */
    @Test
    fun fansOutExtraArgumentSetsUnderToolNameKey() {
        val calls = toolCallsOf(
            """{"tool_name": "webSearch", "args": {"query": "фунгицид купить"}, """ +
                """{"query": "инсектицид купить"}}"""
        )

        assertEquals(listOf("webSearch", "webSearch"), calls.map { it.tool })
    }


    /**
     * Модель дописала лишние наборы аргументов вместо новых вызовов. Дословная выдача POCO F3 на
     * eval-вопросе про выбор из четырёх препаратов — форма воспроизводится там стабильно.
     *
     * После первого набора идут объекты там, где обязан быть ключ. Это не JSON и скобками не
     * чинится, но намерение однозначно: тот же инструмент, разные аргументы.
     */
    @Test
    fun fansOutExtraArgumentSetsIntoSeparateCalls() {
        val calls = toolCallsOf(
            """{"tool": "webSearch", "args": {"query": "Карбіон фунгицид купить"}, """ +
                """{"query": "Ревус Топ фунгицид купить"}, {"query": "Вальтер фунгицид купить"}}"""
        )

        assertEquals(listOf("webSearch", "webSearch", "webSearch"), calls.map { it.tool })
        assertTrue(calls[0].args.contains("Карбіон"), "Получили: ${calls[0].args}")
        assertTrue(calls[1].args.contains("Ревус Топ"), "Получили: ${calls[1].args}")
    }

    /**
     * Имя инструмента вынесено ЗА пределы JSON, ключ без кавычек. Дословная выдача POCO F3 на
     * вопросе про чёрную ножку — вызов стоял в конце связного текста, без открывающего тега:
     *
     *     ...я проведу поиск в интернете.
     *
     *     webSearch{query: "фунгицид для томата купить"}</call>
     *
     * Не находилось ничего: BARE_TOOL_CALL_REGEX ищет `{"tool"`, а его здесь нет. Весь ответ
     * вместе с сырым вызовом уезжал пользователю.
     */
    @Test
    fun parsesCallWhoseNameSitsOutsideTheJson() {
        val calls = toolCallsOf(
            "Информация о затратах не найдена в базе знаний.\n\n" +
                "Для получения актуальной информации я проведу поиск в интернете.\n\n" +
                """webSearch{query: "фунгицид для томата купить"}</call>""",
            REAL_TOOL_NAMES
        )

        assertEquals(listOf("webSearch"), calls.map { it.tool })
        assertTrue(calls.single().args.contains("фунгицид для томата купить"), "Получили: ${calls.single().args}")
    }

    /** Та же форма, но с запятой после имени и внутри тега — тоже живая выдача. */
    @Test
    fun parsesCallWhoseNameIsSeparatedByAComma() {
        val calls = toolCallsOf(
            """<tool_call>searchKnowledge,{"query": "фитофтороз томата"}</tool_call>""",
            REAL_TOOL_NAMES
        )

        assertEquals(listOf("searchKnowledge"), calls.map { it.tool })
        assertTrue(calls.single().args.contains("фитофтороз томата"), "Получили: ${calls.single().args}")
    }

    /**
     * Слово перед скобкой, которое НЕ является инструментом, вызовом не считается — иначе обычный
     * текст начал бы исполняться. Ровно поэтому опознание идёт по списку, а не по форме.
     */
    @Test
    fun doesNotTreatAnArbitraryWordBeforeABraceAsACall() {
        val text = """Формула такая: площадь{га} умножается на норму."""

        assertEquals(emptyList(), toolCallsOf(text, REAL_TOOL_NAMES))
    }

    /**
     * Псевдо-тег с мусором внутри: `</args:}>`. Дословная выдача POCO F3 на вопросе про
     * крапчатость.
     *
     * Форма пробивала обе прежние защиты: TAG_REMNANT_REGEX её не ловит (внутри двоеточие и
     * скобка), а посимвольная чистка углов оставляла `}` из середины мусора — и эта скобка
     * закрывала внешний объект не там, где надо. Вызов не выполнялся, сырой JSON уходил
     * пользователю.
     */
    @Test
    fun parsesCallWhoseClosingTagCarriesGarbageInside() {
        val call = toolCallsOf(
            """<tool_call>{"tool": "searchKnowledge", "args": {"query": "крапчатость листьев томата"}</args:}>"""
        ).single()

        assertEquals("searchKnowledge", call.tool)
        assertTrue(call.args.contains("крапчатость листьев томата"), "Получили: ${call.args}")
    }

    /** Угловые скобки ВНУТРИ строки — часть аргумента: выбрасывать между ними нечего. */
    @Test
    fun keepsAngleBracketedTextInsideStringArguments() {
        val call = toolCallsOf(
            """<tool_call>{"tool": "webSearch", "args": {"query": "температура <25> ночью"}}</tool_call>"""
        ).single()

        assertTrue(call.args.contains("температура <25> ночью"), "Получили: ${call.args}")
    }

    /**
     * Пачка вызовов, у которой последний объект оборван на полуслове: генерация упёрлась в потолок
     * токенов. Дословная выдача POCO F3 на вопросе про крапчатость.
     *
     * Разбор JSON — всё или ничего, поэтому один битый объект уносил с собой и два исправных: не
     * выполнялось ничего, а пользователь получал сырой JSON вместо ответа.
     */
    @Test
    fun executesTheIntactCallsWhenTheLastOneIsCutOff() {
        val calls = toolCallsOf(
            """{"tool": "searchKnowledge", "args": {"query": "крапчасть листьев томата"}}, """ +
                """{"tool": "webSearch", "args": {"query": "фунгицид для томата купить"}}, """ +
                """{"tool_call": "calculateDose", "args": {"areaValue":"""
        )

        assertEquals(listOf("searchKnowledge", "webSearch"), calls.map { it.tool })
        assertTrue(calls.first().args.contains("крапчасть листьев томата"), "Получили: ${calls.first().args}")
    }
    /**
     * Дословная выдача с прогона: открывающий тег на месте, а закрывающий написан с опечаткой
     * (`<tool_call|>`), из-за чего мусорный хвост попадал внутрь JSON и ломал разбор.
     */
    @Test
    fun parsesCallWithMistypedClosingTag() {
        val call = toolCallOf(
            """<tool_call>{"tool": "searchKnowledge", "query": "томат крапчатость листья лечение"}<tool_call|>"""
        )

        assertEquals("searchKnowledge", call?.tool)
        assertTrue(call?.args?.contains("крапчатость") == true, "Аргументы должны уцелеть: ${call?.args}")
    }

    /**
     * Дословная выдача с прогона AgentIntegrationTest на эмуляторе: закрывающий тег выродился в
     * ОДИН символ `>`, и вдобавок пропущена закрывающая скобка внешнего объекта.
     *
     * Этот случай проходил мимо двух починок сразу: TOOL_CALL_TAG_REGEX голый `>` не ловит (в нём
     * нет имени тега), а repairJson дописывал скобку ПОСЛЕ него — получалось `{...}>}`. Вызов не
     * исполнялся, и сырой JSON уходил пользователю как финальный ответ агента.
     */
    @Test
    fun parsesCallWhoseClosingTagCollapsedToBareAngleBracket() {
        val call = toolCallOf("""<tool_call>{"tool": "searchKnowledge", "args": {"query": "фитофтороз томата"}>""")

        assertEquals("searchKnowledge", call?.tool)
        assertTrue(call?.args?.contains("фитофтороз томата") == true, "Аргументы должны уцелеть: ${call?.args}")
    }

    /** Углы внутри строки — часть аргумента, а не разметки, и выброшены быть не должны. */
    @Test
    fun keepsAngleBracketsInsideStringArguments() {
        val call = toolCallOf("""<tool_call>{"tool": "webSearch", "args": {"query": "температура > 25"}}</tool_call>""")

        assertTrue(call?.args?.contains("> 25") == true, "Получили: ${call?.args}")
    }

    /** Тот же случай, но без открывающего тега — модель теряет и его тоже. */
    @Test
    fun parsesBareJsonWithoutAnyTags() {
        val call = toolCallOf("""{"tool": "searchKnowledge", "query": "крапчатость"}""")

        assertEquals("searchKnowledge", call?.tool)
    }

    /**
     * Дословная выдача eval-прогона на вопросе «Почему у томата черная ножка... какие затраты?»:
     * модель написала обычный текст, объявила «я могу выполнить поиск в интернете», и следом
     * поставила голый вызов — без открывающего тега, без закрывающей скобки и с выдуманным
     * `</args>` вместо `</tool_call>`.
     *
     * Раньше ветка голого JSON требовала, чтобы им был ВЕСЬ ответ (`startsWith("{")`), поэтому
     * вызов не распознавался: агент останавливался, webSearch не выполнялся, а JSON уезжал
     * пользователю в конце ответа.
     */
    /**
     * Дословная выдача eval-прогона на вопросе «Почему у томата черная ножка... какие затраты?»:
     * модель написала текст, объявила «могу выполнить поиск в интернете», открыла тег вызова —
     * и закрыла его выдуманным `</args>`, потеряв заодно скобку внешнего объекта.
     *
     * TOOL_CALL_TAG_REGEX такой тег не ловит (имя другое), а repairJson выбрасывает только
     * угловые скобки — буквы `/args` оставались внутри и делали JSON невалидным. webSearch не
     * выполнялся, а сырой вызов уезжал пользователю в конце ответа.
     */
    @Test
    fun parsesCallClosedWithAnInventedTagAfterProse() {
        val call = toolCallOf(
            "Информация о затратах в базе знаний отсутствует. " +
                "Для получения актуальной информации о ценах я могу выполнить поиск в интернете. " +
                """<tool_call>{"tool": "webSearch", "args": {"query": "фунгицид для томата купить"}</args>"""
        )

        assertEquals("webSearch", call?.tool)
        assertTrue(call?.args?.contains("фунгицид для томата купить") == true, "Получили: ${call?.args}")
    }

    /** Та же форма, но открывающий тег модель потеряла — вторая ветка разбора. */
    @Test
    fun parsesBareCallThatFollowsPlainProse() {
        val call = toolCallOf(
            "Информация о затратах в базе знаний отсутствует. " +
                "Для получения актуальной информации о ценах я могу выполнить поиск в интернете. " +
                """{"tool": "webSearch", "args": {"query": "фунгицид для томата купить"}</args>"""
        )

        assertEquals("webSearch", call?.tool)
        assertTrue(call?.args?.contains("фунгицид для томата купить") == true, "Получили: ${call?.args}")
    }

    /** Текст без вызова обязан остаться текстом, даже если в нём есть фигурные скобки. */
    @Test
    fun leavesProseWithBracesAlone() {
        val answer = "Схема обработки: {опрыскивание раз в 10 дней}. Возбудитель — Phytophthora infestans."

        assertEquals(null, toolCallOf(answer))
        assertEquals(answer, textOf(answer))
    }

    /** Там же: аргументы лежат на верхнем уровне, а не во вложенном "args". */
    @Test
    fun takesTopLevelFieldsAsArgumentsWhenArgsIsMissing() {
        val call = toolCallOf("""{"tool": "searchKnowledge", "query": "крапчатость листьев"}""")

        assertTrue(
            call?.args?.contains("крапчатость листьев") == true,
            "Аргументы не должны потеряться, получили: ${call?.args}"
        )
    }

    @Test
    fun stillPrefersNestedArgsWhenBothArePresent() {
        val call = toolCallOf("""<tool_call>{"tool": "webSearch", "args": {"query": "нужное"}, "query": "лишнее"}</tool_call>""")

        assertTrue(call?.args?.contains("нужное") == true, "Получили: ${call?.args}")
        assertTrue(call?.args?.contains("лишнее") != true, "Вложенный args должен побеждать: ${call?.args}")
    }

    @Test
    fun doesNotTreatPlainJsonWithoutToolFieldAsCall() {
        assertEquals(null, toolCallOf("""{"результат": "просто json в ответе"}"""))
    }
}

/**
 * Модель регулярно ОБЪЯВЛЯЕТ вызов вместо того, чтобы его сделать. Все образцы — дословные
 * фрагменты ответов с телефона.
 */
class AnnouncedCallTest {

    @Test
    fun spotsAToolNamedButNotCalled() {
        val answer = "Поскольку вы спрашивали о стоимости, я могу поискать, но для этого " +
            "потребуется инструмент webSearch."

        assertEquals("webSearch", announcedButNotCalled(answer, REAL_TOOL_NAMES))
    }

    @Test
    fun ignoresAnAnswerThatAlreadyContainsACall() {
        val answer = """Сейчас поищу. <tool_call>{"tool": "webSearch", "args": {"query": "фунгицид"}}</tool_call>"""

        assertNull(announcedButNotCalled(answer, REAL_TOOL_NAMES))
    }

    /** Упоминание отработавшего инструмента — нормальная часть ответа, а не забытый вызов. */
    @Test
    fun ignoresAMentionOfAToolThatIsNotOnTheCandidateList() {
        val answer = "Я искал через searchKnowledge, но ничего не нашёл."

        assertNull(announcedButNotCalled(answer, REAL_TOOL_NAMES - "searchKnowledge"))
    }

    @Test
    fun ignoresAPlainAnswerWithoutAnnouncements() {
        val answer = "Возбудитель вершинной гнили — кальциевое голодание плода."

        assertNull(announcedButNotCalled(answer, REAL_TOOL_NAMES))
    }
}

/**
 * Восьмая форма брака, найденная eval-прогоном: аргументы без скобок вообще, парами
 * `ключ="значение"`, закрыто как XML-тег. JSON тут нет ни в каком виде.
 */
class BareArgumentCallTest {

    @Test
    fun parsesArgumentsWrittenWithoutAnyBraces() {
        val calls = toolCallsOf(
            """<tool_call>searchKnowledge,query="крапчатость листьев томат лечение"/>""",
            REAL_TOOL_NAMES
        )

        assertEquals(listOf("searchKnowledge"), calls.map { it.tool })
        assertTrue(calls[0].args.contains("крапчатость листьев томат лечение"), "Получили: ${calls[0].args}")
    }

    /** Та же форма с двоеточием вместо `=` и вовсе без тега — дословная выдача с телефона. */
    @Test
    fun parsesBareArgumentsWrittenWithAColon() {
        val calls = toolCallsOf(
            """searchKnowledge,query: "крапчатость листьев томат лечение"""",
            REAL_TOOL_NAMES
        )

        assertEquals(listOf("searchKnowledge"), calls.map { it.tool })
        assertTrue(calls[0].args.contains("крапчатость листьев томат лечение"), "Получили: ${calls[0].args}")
    }

    @Test
    fun parsesSeveralBareArguments() {
        val calls = toolCallsOf(
            """<tool_call>webSearch,query="фунгицид купить",recency="w"</tool_call>""",
            REAL_TOOL_NAMES
        )

        assertEquals(listOf("webSearch"), calls.map { it.tool })
        assertTrue(calls[0].args.contains("фунгицид купить"), "Получили: ${calls[0].args}")
        assertTrue(calls[0].args.contains("\"w\""), "Получили: ${calls[0].args}")
    }
}

/** Формулировки, которыми модель перекладывает вызов на пользователя. Все — с телефона. */
class AnnouncedCallPhrasingTest {

    @Test
    fun spotsATooltoldToTheUserInsteadOfCalled() {
        val answer = "Для получения информации о стоимости препаратов и их покупке, пожалуйста, " +
            "используйте инструмент `webSearch`."

        assertEquals("webSearch", announcedButNotCalled(answer, listOf("webSearch", "calculateDose")))
    }

    @Test
    fun spotsAPromiseWithoutAToolName() {
        val answer = "Если вам нужна информация о конкретных препаратах, я могу поискать."

        assertEquals("webSearch", announcedButNotCalled(answer, listOf("webSearch")))
    }

    @Test
    fun staysQuietWhenTheAnswerIsJustAnAnswer() {
        val answer = "Возбудитель — вирус ToMoV, переносчик — белокрылка."

        assertNull(announcedButNotCalled(answer, listOf("webSearch", "calculateDose")))
    }
}
