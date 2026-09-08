package link.agroculturescare.document

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import link.agroculturescare.document.model.DocumentChunk

/*
 * Названия и тексты — дословно из bolezni-tomat.pdf: две строки, которые эвристика «уехавшего
 * заголовка» подобрала вне области записей (выходные данные на странице 2 и словарь терминов на
 * странице 75), и настоящая запись рядом с ними для сравнения.
 */
class SectionlessEntryTest {

    private fun chunk(text: String, title: String?, section: String?) =
        DocumentChunk(id = 0, page = 1, text = text, section = section, title = title)

    /** Выходные данные, страница 2: ни одного раздела за строкой — значит это не запись. */
    @Test
    fun dropsATitleTakenFromTheFrontMatter() {
        val chunks = listOf(
            chunk("Руководство по болезням\nтомата", title = "Последняя редакция в 1997", section = null)
        )

        assertNull(dropTitlesOfSectionlessEntries(chunks).single().title)
    }

    /** Словарь терминов, страница 75: то же самое, и по той же причине. */
    @Test
    fun dropsATitleTakenFromTheGlossary() {
        val chunks = listOf(
            chunk(
                "Гриб (fungus, pl. fungi): микроскопический организм с клетками нитевидной формы.",
                title = "Гипокотиль см. Подсемядольное колено",
                section = null
            )
        )

        assertNull(dropTitlesOfSectionlessEntries(chunks).single().title)
    }

    /** У настоящей записи разделы есть — её трогать нельзя. */
    @Test
    fun keepsTheTitleOfARealEntry() {
        val chunks = listOf(
            chunk("Возбудитель болезни:\nAlternaria solani", title = "Бурая пятнистость пасленовых", section = "Возбудитель болезни"),
            chunk("Повреждения на листьях сеянцев.", title = "Бурая пятнистость пасленовых", section = null)
        )

        val fixed = dropTitlesOfSectionlessEntries(chunks)

        assertEquals("Бурая пятнистость пасленовых", fixed[0].title)
        assertEquals(
            "Бурая пятнистость пасленовых",
            fixed[1].title,
            "Блок подписей без раздела — часть записи, у которой разделы есть"
        )
    }
}
