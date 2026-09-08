package link.agroculturescare

import androidx.compose.ui.text.LinkAnnotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/*
 * Все образцы — дословные фрагменты ответов Gemma с телефона, а не придуманные.
 */
class MarkdownTest {

    @Test
    fun stripsBoldMarkersFromTheVisibleText() {
        val text = markdownToAnnotated("**Меры борьбы:** опрыскивание фунгицидами")

        assertEquals("Меры борьбы: опрыскивание фунгицидами", text.text)
    }

    @Test
    fun turnsBulletMarkersIntoBullets() {
        val text = markdownToAnnotated("*   Использование устойчивых сортов\n2. Севооборот")

        assertEquals("•  Использование устойчивых сортов\n•  Севооборот", text.text)
    }

    /*
     * Ради этого всё и делалось: без ссылки предложение из webSearch невозможно ни проверить, ни
     * купить. В тексте должно остаться НАЗВАНИЕ препарата, а URL — уйти в ссылку.
     */
    @Test
    fun keepsTheProductNameVisibleAndTheUrlClickable() {
        val text = markdownToAnnotated(
            "[Свитч 10 г](https://rozetka.com.ua/p123) — ориентировочно 450 грн, магазин Rozetka"
        )

        assertEquals("Свитч 10 г — ориентировочно 450 грн, магазин Rozetka", text.text)
        val links = text.getLinkAnnotations(0, text.length)
        assertEquals(1, links.size, "Ожидали одну ссылку, получили ${links.size}")
        assertEquals("https://rozetka.com.ua/p123", (links.first().item as LinkAnnotation.Url).url)
    }

    /** `**[Название](url)**` — модель пишет и так; разметка одного правила не должна съесть другое. */
    @Test
    fun handlesALinkWrappedInBold() {
        val text = markdownToAnnotated("**[Курзат Р](https://shop.ua/k)** — 320 грн")

        assertEquals("Курзат Р — 320 грн", text.text)
        assertEquals(1, text.getLinkAnnotations(0, text.length).size)
    }

    @Test
    fun leavesPlainTextAlone() {
        val plain = "Возбудитель болезни: Phytophthora infestans. Описаны четыре расы."

        assertEquals(plain, markdownToAnnotated(plain).text)
    }

    /** Незакрытая звёздочка — не разметка: обрывать на ней текст нельзя. */
    @Test
    fun keepsUnpairedAsterisksAsText() {
        val text = markdownToAnnotated("расход 2 * 3 литра")

        assertTrue(text.text.contains("2 * 3"), "Получили: ${text.text}")
    }
}

/** Курсив одной звёздочкой: им модель пишет латинские названия возбудителей. */
class MarkdownItalicTest {

    @Test
    fun stripsItalicMarkersAroundALatinName() {
        val text = markdownToAnnotated("Возбудитель: *Phytophthora infestans*.")

        assertEquals("Возбудитель: Phytophthora infestans.", text.text)
    }

    @Test
    fun leavesMultiplicationAlone() {
        assertEquals("расход 2 * 3 литра", markdownToAnnotated("расход 2 * 3 литра").text)
    }

    @Test
    fun stillHandlesBold() {
        assertEquals("Меры борьбы: опрыскивание", markdownToAnnotated("**Меры борьбы:** опрыскивание").text)
    }
}
