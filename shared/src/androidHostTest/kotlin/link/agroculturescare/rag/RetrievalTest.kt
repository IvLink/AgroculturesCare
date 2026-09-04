package link.agroculturescare.rag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.retrieval.NO_RELEVANT_CONTEXT_MESSAGE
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

    @Test
    fun omitsMissingMetadataMarkers() {
        val context = buildContext(listOf(document("просто текст", title = null, section = null)))

        assertTrue(context.contains("просто текст"))
        assertTrue(!context.contains("[section="), "Не ожидали пустой маркер раздела: $context")
        assertTrue(!context.contains("[title="), "Не ожидали пустой маркер записи: $context")
    }
}
