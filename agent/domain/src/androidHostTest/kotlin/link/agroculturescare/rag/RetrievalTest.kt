package link.agroculturescare.rag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.retrieval.NO_RELEVANT_CONTEXT_MESSAGE
import link.agroculturescare.agent.llm.MAX_TOOL_RESULT_CHARS
import link.agroculturescare.rag.retrieval.buildContext
import link.agroculturescare.rag.retrieval.capPerSection

private fun document(
    text: String,
    title: String?,
    section: String?,
    page: Int = 1
) = RetrievedDocument(text = text, relevance = 0.9f, page = page, section = section, title = title)

class SectionCapTest {

    @Test
    fun capsRepeatedSectionOfTheSameEntry() {
        val documents = listOf(
            document("a", title = "Фитофтороз", section = "Симптомы"),
            document("b", title = "Фитофтороз", section = "Симптомы"),
            document("c", title = "Фитофтороз", section = "Симптомы")
        )

        val selected = capPerSection(documents, maxPerSection = 2, maxTotal = 6)

        assertEquals(2, selected.size)
        assertEquals(listOf("a", "b"), selected.map { it.text })
    }

    /**
     * Ключевое поведение порта: справочник называет разделы одинаково для каждой болезни,
     * поэтому лимит считается по паре (title, section) — "Симптомы" фитофтороза не должны
     * отъедать слот у "Симптомы" другой болезни (см. capPerSection).
     */
    @Test
    fun givesSameSectionOfDifferentEntriesSeparateSlots() {
        val documents = listOf(
            document("a", title = "Фитофтороз", section = "Симптомы"),
            document("b", title = "Фитофтороз", section = "Симптомы"),
            document("c", title = "Крапчатость листьев", section = "Симптомы"),
            document("d", title = "Крапчатость листьев", section = "Симптомы")
        )

        val selected = capPerSection(documents, maxPerSection = 2, maxTotal = 6)

        assertEquals(4, selected.size)
        assertEquals(listOf("a", "b", "c", "d"), selected.map { it.text })
    }

    @Test
    fun respectsMaxTotal() {
        val documents = (1..10).map { document("chunk$it", title = "Болезнь $it", section = "Симптомы") }

        val selected = capPerSection(documents, maxPerSection = 2, maxTotal = 6)

        assertEquals(6, selected.size)
    }

    @Test
    fun keepsInputOrder() {
        val documents = listOf(
            document("first", title = "A", section = "Симптомы"),
            document("second", title = "B", section = "Симптомы"),
            document("third", title = "C", section = "Симптомы")
        )

        val selected = capPerSection(documents, maxPerSection = 1, maxTotal = 3)

        assertEquals(listOf("first", "second", "third"), selected.map { it.text })
    }

    @Test
    fun treatsMissingMetadataAsItsOwnSection() {
        val documents = listOf(
            document("a", title = null, section = null),
            document("b", title = null, section = null),
            document("c", title = null, section = null)
        )

        val selected = capPerSection(documents, maxPerSection = 2, maxTotal = 6)

        assertEquals(2, selected.size)
    }
}

class ContextBuilderTest {

    @Test
    fun reportsNoRelevantContextForEmptyResult() {
        assertEquals(NO_RELEVANT_CONTEXT_MESSAGE, buildContext(emptyList()))
    }

    @Test
    fun marksEachFragmentWithTitleAndSectionAndSeparatesThem() {
        val context = buildContext(
            listOf(
                document("Возбудитель — Phytophthora infestans", title = "Фитофтороз", section = "Возбудитель болезни", page = 51),
                document("Возбудитель — вирус ToMoV", title = "Крапчатость листьев", section = "Возбудитель болезни", page = 42)
            )
        )

        assertTrue(context.contains("[page=51]"), "Ожидали маркер страницы, получили: $context")
        assertTrue(context.contains("[section=Возбудитель болезни]"), "Ожидали маркер раздела: $context")
        assertTrue(context.contains("[title=Фитофтороз]"), "Ожидали маркер записи: $context")
        assertTrue(context.contains("[title=Крапчатость листьев]"), "Ожидали маркер второй записи: $context")
        assertTrue(
            context.contains("\n\n---\n\n"),
            "Ожидали явный разделитель между фрагментами разных записей, получили: $context"
        )
    }

    /*
     * Живой сбой, из-за которого бюджет вообще появился: на вопросе «чем лечить крапчатость
     * листьев» поиск нашёл и «Симптомы», и «Меры борьбы», но результат резался по хвосту на 1000
     * символов — и до модели доходили только «Возбудитель» с «Условиями развития». Молча.
     */
    /*
     * Целая запись справочника — это ~2500 символов, ровно продовый бюджет результата инструмента
     * (MAX_TOOL_RESULT_CHARS). Проверяем то, что было сломано вживую: на этом бюджете разделы
     * доходят ЦЕЛИКОМ, а не огрызками. Раньше бюджет был 1000 (заниженная оценка символов на
     * токен), «Меры борьбы» обрывались на полуслове, и модель отвечала, что мер борьбы нет.
     */
    @Test
    fun keepsEverySectionWholeAtTheProductionBudget() {
        val documents = listOf(
            document("A".repeat(550), title = "Желтая курчавость", section = "Возбудитель болезни"),
            document("B".repeat(550), title = "Желтая курчавость", section = "Симптомы"),
            document("C".repeat(550), title = "Желтая курчавость", section = "Меры борьбы")
        )

        val context = buildContext(documents, budgetChars = MAX_TOOL_RESULT_CHARS)

        assertTrue(context.contains("C".repeat(550)), "«Меры борьбы» обязаны дойти целиком: $context")
        assertTrue(context.contains("B".repeat(550)), "«Симптомы» тоже: $context")
        assertTrue(!context.contains("…"), "Резать на этом бюджете нечего: $context")
        assertTrue(context.length <= MAX_TOOL_RESULT_CHARS, "Бюджет превышен: ${context.length}")
    }

    /*
     * Смысл именно РАВНОГО дележа: длинный раздел не должен съедать место короткого только потому,
     * что стоит выше по рангу.
     */
    @Test
    fun keepsShortFragmentsWholeAndCutsOnlyTheLongOnes() {
        val documents = listOf(
            document("короткий", title = "Фитофтороз", section = "Возбудитель болезни"),
            document("D".repeat(2000), title = "Фитофтороз", section = "Условия развития болезни"),
            document("E".repeat(2000), title = "Фитофтороз", section = "Меры борьбы")
        )

        val context = buildContext(documents, budgetChars = 900)

        assertTrue(context.contains("короткий"), "Короткий фрагмент влезал целиком: $context")
        assertTrue(context.contains("D"), "Длинному фрагменту тоже полагается доля: $context")
        assertTrue(context.contains("E"), "И второму длинному тоже: $context")
        assertTrue(context.length <= 900, "Бюджет превышен: ${context.length}")
    }

    @Test
    fun dropsFragmentsThatCannotGetAUsefulShareAndNamesThem() {
        val documents = (1..8).map { index ->
            document("F".repeat(300), title = "Фитофтороз", section = "Раздел $index")
        }

        val context = buildContext(documents, budgetChars = 600)

        assertTrue(context.contains("не поместилось"), "О выброшенных надо сказать: $context")
        assertTrue(context.length <= 600, "Бюджет превышен: ${context.length}")
    }

    @Test
    fun saysNothingAboutOmissionsWhenEverythingFits() {
        val context = buildContext(
            listOf(document("короткий текст", title = "Фитофтороз", section = "Меры борьбы")),
            budgetChars = 1000
        )

        assertTrue(!context.contains("не поместилось"), "Нечего было терять, получили: $context")
        assertTrue(!context.contains("…"), "Ничего не резали, получили: $context")
    }

    @Test
    fun namesTheRecordOnceWhenEveryFragmentComesFromIt() {
        val context = buildContext(
            listOf(
                document("текст один", title = "Фитофтороз", section = "Симптомы", page = 51),
                document("текст два", title = "Фитофтороз", section = "Меры борьбы", page = 51)
            ),
            budgetChars = 1000
        )

        assertEquals(
            1,
            Regex("\\[title=Фитофтороз]").findAll(context).count(),
            "Одна запись — одна шапка, повторение съедает бюджет: $context"
        )
        assertTrue(context.contains("[section=Меры борьбы]"), "Разделы обязаны остаться у каждого: $context")
    }

    /*
     * Заголовок повторяется в шапке И внутри текста: DocumentChunk.retrievalText() приписывает его
     * спереди ради эмбеддинга. Модели второй экземпляр не нужен, а бюджет он ест.
     */
    @Test
    fun stripsTheTitleAnchorFromTheFragmentText() {
        val context = buildContext(
            listOf(document("Фитофтороз\n\nМеры борьбы: обработка", title = "Фитофтороз", section = "Меры борьбы")),
            budgetChars = 1000
        )

        assertEquals(
            1,
            Regex("Фитофтороз").findAll(context).count(),
            "Название записи должно встречаться один раз: $context"
        )
        assertTrue(context.contains("Меры борьбы: обработка"), "Сам текст обязан остаться: $context")
    }

    @Test
    fun omitsMissingMetadataMarkers() {
        val context = buildContext(listOf(document("просто текст", title = null, section = null)))

        assertTrue(context.contains("просто текст"))
        assertTrue(!context.contains("[section="), "Не ожидали пустой маркер раздела: $context")
        assertTrue(!context.contains("[title="), "Не ожидали пустой маркер записи: $context")
    }
}
