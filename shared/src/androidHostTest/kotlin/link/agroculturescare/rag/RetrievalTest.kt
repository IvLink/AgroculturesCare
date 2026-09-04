package link.agroculturescare.rag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.retrieval.NO_RELEVANT_CONTEXT_MESSAGE
import link.agroculturescare.rag.retrieval.buildContext
import link.agroculturescare.rag.retrieval.RELEVANCE_MAX_DISTANCE
import link.agroculturescare.rag.retrieval.capPerSection
import link.agroculturescare.rag.retrieval.gateRelevant
import link.agroculturescare.rag.retrieval.keepRelevantEntries

private fun document(
    text: String,
    title: String?,
    section: String?,
    page: Int = 1
) = RetrievedDocument(text = text, distance = 0.1, page = page, section = section, title = title)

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

class RelevanceGateTest {

    /**
     * Границы взяты из реального замера (RelevanceDistanceProbeTest): темы документа лежат
     * в 0.0825…0.1324, посторонние запросы — от 0.1828. Тест фиксирует, что порог реально
     * разделяет эти две группы, чтобы случайная правка константы это сломала заметно.
     */
    @Test
    fun keepsInDomainDistancesAndDropsOutOfDomainOnes() {
        val documents = listOf(
            document("крапчатость", title = "Крапчатость листьев томата", section = "Симптомы").copy(distance = 0.0825),
            document("фитофтороз", title = "Фитофтороз", section = "Возбудитель болезни").copy(distance = 0.1324),
            document("борщ", title = null, section = null).copy(distance = 0.1828),
            document("мнемоника", title = "Мозаика томата", section = null).copy(distance = 0.2240)
        )

        val relevant = gateRelevant(documents)

        assertEquals(listOf("крапчатость", "фитофтороз"), relevant.map { it.text })
    }

    @Test
    fun returnsEmptyWhenEverythingIsTooFar() {
        val documents = listOf(
            document("борщ", title = null, section = null).copy(distance = 0.1828),
            document("роутер", title = null, section = null).copy(distance = 0.1968)
        )

        assertTrue(gateRelevant(documents).isEmpty())
    }

    /**
     * Пустая выдача gate должна доехать до модели как явное "не нашёл", а не как пустой контекст.
     */
    @Test
    fun emptyGateResultBecomesNoRelevantContextMessage() {
        assertEquals(NO_RELEVANT_CONTEXT_MESSAGE, buildContext(gateRelevant(emptyList())))
    }

    @Test
    fun keepsDocumentExactlyAtThreshold() {
        val documents = listOf(document("на границе", title = "X", section = "Y").copy(distance = RELEVANCE_MAX_DISTANCE))

        assertEquals(1, gateRelevant(documents).size)
    }
}

/**
 * Отбор записей справочника: именно он закрывает cross-contamination — retrieval ранжирует
 * верно, но в хвосте выдачи идут похожие разделы соседних болезней, и модель пересказывала их
 * как факты о запрошенной (см. docs/rag-cross-contamination.md).
 */
class EntryFilterTest {

    /** Дословно замер по вопросу про фитофтороз (ContaminationProbeTest). */
    @Test
    fun dropsOtherDiseasesFromTheTailOfResults() {
        val documents = listOf(
            document("меры", title = "Фитофтороз", section = "Меры борьбы").copy(distance = 0.1045),
            document("общее", title = "Фитофтороз", section = null).copy(distance = 0.1137),
            document("условия", title = "Фитофтороз", section = "Условия развития").copy(distance = 0.1176),
            document("чужое1", title = "Бурая пятнистость листьев", section = null).copy(distance = 0.1222),
            document("чужое2", title = "Сухая гниль плодов", section = "Меры борьбы").copy(distance = 0.1289)
        )

        val kept = keepRelevantEntries(documents)

        assertEquals(3, kept.size)
        assertTrue(kept.all { it.title == "Фитофтороз" }, "Ожидали только записи про фитофтороз: ${kept.map { it.title }}")
    }

    @Test
    fun keepsSecondEntryWhenItIsEquallyRelevant() {
        val documents = listOf(
            document("a", title = "Фитофтороз", section = null).copy(distance = 0.1045),
            document("b", title = "Альтернариоз", section = null).copy(distance = 0.1100)
        )

        val kept = keepRelevantEntries(documents)

        assertEquals(2, kept.size, "Две одинаково релевантные записи должны остаться обе")
    }

    @Test
    fun keepsAllChunksOfTheWinningEntryEvenFarOnes() {
        val documents = listOf(
            document("близко", title = "Антракноз", section = "Меры борьбы").copy(distance = 0.1324),
            document("далеко", title = "Антракноз", section = "Распространение").copy(distance = 0.1621),
            document("чужое", title = "Альтернариозный рак", section = null).copy(distance = 0.1697)
        )

        val kept = keepRelevantEntries(documents)

        assertEquals(listOf("близко", "далеко"), kept.map { it.text })
    }

    @Test
    fun handlesEmptyInput() {
        assertTrue(keepRelevantEntries(emptyList()).isEmpty())
    }

    @Test
    fun treatsChunksWithoutTitleAsTheirOwnEntry() {
        val documents = listOf(
            document("без записи", title = null, section = null).copy(distance = 0.10),
            document("чужая запись", title = "Другая болезнь", section = null).copy(distance = 0.15)
        )

        val kept = keepRelevantEntries(documents)

        assertEquals(1, kept.size)
        assertEquals("без записи", kept.single().text)
    }
}
