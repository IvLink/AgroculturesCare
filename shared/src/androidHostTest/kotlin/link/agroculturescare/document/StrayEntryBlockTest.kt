package link.agroculturescare.document

import kotlin.test.Test
import kotlin.test.assertEquals
import link.agroculturescare.document.model.DocumentChunk

/**
 * Возврат «уехавших» блоков подписей своей записи — причина cross-contamination в ответах
 * (см. docs/rag-cross-contamination.md).
 *
 * Проверяется сама функция, а не chunker целиком: восстановление заголовков в chunker'е завязано
 * на структурные особенности реального PDF (заголовок записи «уезжает» в её конец), и синтетикой
 * это достоверно не воспроизводится — попытка дала title=null и проверяла не то. Сквозная
 * проверка на настоящем документе — StrayCaptionProbeTest в androidDeviceTest.
 */
class StrayEntryBlockTest {

    private fun chunk(text: String, title: String?, section: String?) =
        DocumentChunk(id = 0, page = 1, text = text, section = section, title = title)

    /** Дословно случай со страницы 29 реального справочника. */
    @Test
    fun returnsStrayCaptionBlockToItsOwnEntry() {
        val chunks = listOf(
            chunk("Серая гниль\nBotrytis cinerea.", title = "Серая гниль", section = "Возбудитель болезни"),
            chunk(
                "Серая гниль\nБеловатые кольца, являющиеся признаком ботритиозной пятнистости.",
                title = "Фитофтороз (фитофторозная гниль) пасленовых",
                section = null
            )
        )

        val fixed = reattributeStrayEntryBlocks(chunks)

        assertEquals(
            "Серая гниль",
            fixed[1].title,
            "Блок подписей должен вернуться своей записи, а не остаться под фитофторозом"
        )
    }

    @Test
    fun leavesChunksWithSectionAlone() {
        val chunks = listOf(
            chunk("Антракноз\nColletotrichum coccodes.", title = "Антракноз", section = "Возбудитель болезни"),
            chunk("Антракноз\nчужой текст", title = "Фитофтороз", section = "Меры борьбы")
        )

        val fixed = reattributeStrayEntryBlocks(chunks)

        assertEquals("Фитофтороз", fixed[1].title, "Чанк с разделом трогать нельзя — он часть своей записи")
    }

    @Test
    fun leavesBlockAloneWhenFirstLineIsNotAKnownEntry() {
        val chunks = listOf(
            chunk("Антракноз\nтекст", title = "Антракноз", section = "Симптомы"),
            chunk("Просто подпись к иллюстрации", title = "Антракноз", section = null)
        )

        val fixed = reattributeStrayEntryBlocks(chunks)

        assertEquals("Антракноз", fixed[1].title)
    }

    @Test
    fun leavesBlockAloneWhenItAlreadyBelongsToThatEntry() {
        val chunks = listOf(
            chunk("Антракноз\nподпись", title = "Антракноз", section = null),
            chunk("Антракноз\nтекст", title = "Антракноз", section = "Симптомы")
        )

        val fixed = reattributeStrayEntryBlocks(chunks)

        assertEquals("Антракноз", fixed[0].title)
    }

    @Test
    fun handlesDocumentWithoutTitles() {
        val chunks = listOf(chunk("какой-то текст", title = null, section = null))

        assertEquals(chunks, reattributeStrayEntryBlocks(chunks))
    }
}
