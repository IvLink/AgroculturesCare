package link.agroculturescare.document

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import link.agroculturescare.document.model.DocumentPage

/*
 * Форма реального справочника в миниатюре. Важна не только структура разделов, но и то, ГДЕ стоит
 * название записи: PDFTextStripper выносит его в хвост своей же записи, и chunker применяет его
 * задним числом (см. resolveZoneOnStrayTitle). Название после разделов — не описка в фикстуре.
 */
private fun entry(name: String, pathogen: String, control: String) = """
    Возбудитель болезни:
    $pathogen

    Меры борьбы:
    $control

    $name
""".trimIndent()

class SectionVocabularyTest {

    @Test
    fun countsRepeatingHeadingsAsSectionsAndSingleOnesAsSomethingElse() {
        val pages = listOf(
            entry("Фитофтороз", "Phytophthora infestans.", "Обработка фунгицидом."),
            entry("Альтернариоз", "Alternaria solani.", "Севооборот."),
            entry("Антракноз", "Colletotrichum coccodes.", "Уборка растительных остатков."),
            "Тли:\nТли повреждают растения, высасывая соки."
        )

        val vocabulary = discoverSectionVocabulary(pages)

        assertTrue("Возбудитель болезни" in vocabulary, "Раздел повторяется трижды: $vocabulary")
        assertTrue("Меры борьбы" in vocabulary, "И этот тоже: $vocabulary")
        assertTrue("Тли" !in vocabulary, "Имя записи разделом не является: $vocabulary")
    }

    /*
     * Живой сбой: в контекст про жёлтую курчавость приезжал фрагмент [section=Тли] под заголовком
     * «Желтая курчавость листьев томата» и занимал место, на котором должны были стоять «Меры
     * борьбы». Имя другой записи не должно продлевать предыдущую.
     */
    @Test
    fun doesNotLetAnUnknownHeadingInheritThePreviousEntryTitle() {
        val pages = listOf(
            entry("Фитофтороз", "Phytophthora infestans.", "Обработка фунгицидом."),
            entry("Альтернариоз", "Alternaria solani.", "Севооборот."),
            entry("Желтая курчавость", "Вирус TYLCV.", "Устойчивые сорта."),
            "Тли:\nТли повреждают растения, высасывая соки из листьев."
        ).mapIndexed { index, text -> DocumentPage(number = index + 1, text = text) }

        val chunks = splitIntoChunks(pages)

        val aphids = chunks.single { it.text.contains("высасывая соки") }
        assertNull(aphids.title, "Чужой текст под чужим названием — то, ради чего всё это: $aphids")
        assertNull(aphids.section, "«Тли» — не раздел схемы документа: $aphids")

        val control = chunks.single { it.section == "Меры борьбы" && it.text.contains("Устойчивые") }
        assertEquals("Желтая курчавость", control.title, "Свои разделы запись терять не должна")
    }
}
