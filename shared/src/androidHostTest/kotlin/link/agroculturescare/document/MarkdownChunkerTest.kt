package link.agroculturescare.document

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/*
 * Все образцы — дословные куски docs/bolezni-tomat.md, включая ту самую запись, на которой
 * разбор PDF ошибался (Early blight -> «Бурая пятнистость пасленовых»).
 */
private val BOOK = """
# Грибные болезни

## Бурая пятнистость пасленовых

### Возбудитель болезни

Alternaria solani

### Симптомы

Обычно они появляются сначала на более старых листьях как некротические зоны.

### Меры борьбы

Опрыскивание фунгицидами.

# Распространенные переносчики вирусов томата

Тли, белокрылки, трипсы и цикадки относятся к переносчикам вирусов.

## Белокрылки

### Возбудитель болезни

Bemisia tabaci
""".trimIndent()

class MarkdownChunkerTest {

    private val chunks = splitMarkdownIntoChunks(BOOK)

    /** Реальный asset интеграционных тестов: название болезни не должно заменять проверку раздела. */
    @Test
    fun bundledMarkdownPreservesTheLateBlightEntryAndItsPathogen() {
        val bundledChunks = splitMarkdownIntoChunks(File("src/androidMain/assets/bolezni-tomat.md").readText())
        val entry = bundledChunks.filter { it.title == "Фитофтороз (фитофторозная гниль) пасленовых" }

        assertEquals(
            setOf("Возбудитель болезни", "Распространение", "Симптомы", "Условия развития болезни", "Меры борьбы"),
            entry.map { it.section }.toSet()
        )
        assertEquals(
            "Phytophthora infestans. Описаны четыре расы.",
            entry.single { it.section == "Возбудитель болезни" }.text
        )
        assertTrue(entry.all { it.page == 0 }, "В Markdown нет PDF-номеров страниц")
    }

    @Test
    fun readsTheEntryAndItsSectionsFromHeadingLevels() {
        val entry = chunks.filter { it.title == "Бурая пятнистость пасленовых" }

        assertEquals(
            listOf("Возбудитель болезни", "Симптомы", "Меры борьбы"),
            entry.map { it.section }
        )
        assertEquals("Alternaria solani", entry.first().text)
    }

    /** Глава — это оглавление, а не болезнь: под её названием записи быть не должно. */
    @Test
    fun neverTurnsAChapterIntoAnEntry() {
        assertNull(chunks.firstOrNull { it.title == "Грибные болезни" })
        assertNull(chunks.firstOrNull { it.title == "Распространенные переносчики вирусов томата" })
    }

    /*
     * Вводный абзац главы не относится ни к одной записи. Под названием главы он стал бы ложной
     * записью — ровно тем, от чего мы уходим, отказываясь от разбора PDF.
     */
    @Test
    fun dropsTheTextThatBelongsToNoEntry() {
        val leaked = chunks.filter { it.text.contains("относятся к переносчикам") }

        assertTrue(leaked.isEmpty(), "Вводный текст главы попал в индекс под: ${leaked.map { it.title }}")
    }

    /** Вредители — такие же записи, как болезни: вопрос «белокрылка» обязан их находить. */
    @Test
    fun readsAPestAsAnEntryOfItsOwn() {
        assertEquals("Bemisia tabaci", chunks.single { it.title == "Белокрылки" }.text)
    }

    /** Якорь для эмбеддинга: название записи должно стоять в начале текста, а не теряться. */
    @Test
    fun anchorsEveryChunkWithItsEntryName() {
        val symptoms = chunks.single { it.section == "Симптомы" }

        assertTrue(symptoms.retrievalText().startsWith("Бурая пятнистость пасленовых"))
    }
}
