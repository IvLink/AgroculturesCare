package link.agroculturescare.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/*
 * Образец — дословный фрагмент ответа с телефона (eval-вопрос [5]): модель пересказала результат
 * поиска вместе с нашими шапками.
 */
class InternalMarkersTest {

    @Test
    fun removesContextMarkersFromTheAnswer() {
        val answer = stripInternalMarkers(
            "[title=Крапчатость листьев томата]\nВозбудитель болезни: вирус ToMoV"
        )

        assertEquals("Возбудитель болезни: вирус ToMoV", answer)
    }

    @Test
    fun removesEveryMarkerKind() {
        val answer = stripInternalMarkers("[page=67] [section=Меры борьбы] [title=Фитофтороз]\nОпрыскивание")

        assertEquals("Опрыскивание", answer)
        assertFalse(answer.contains("["))
    }

    /** Ссылка на товар — тоже квадратные скобки, но её трогать нельзя. */
    @Test
    fun keepsMarkdownLinks() {
        val answer = stripInternalMarkers("[Свитч](https://shop.ua/s) — 450 грн")

        assertEquals("[Свитч](https://shop.ua/s) — 450 грн", answer)
    }

    @Test
    fun keepsPlainTextIntact() {
        val plain = "Возбудитель — Phytophthora infestans. Меры борьбы: опрыскивание."

        assertEquals(plain, stripInternalMarkers(plain))
    }

    @Test
    fun doesNotLeaveEmptyGapsBehind() {
        val answer = stripInternalMarkers("Текст\n\n[page=1]\n\n[section=Симптомы]\n\nЕщё текст")

        assertTrue(answer.contains("Текст\n\nЕщё текст"), "Получили: $answer")
    }
}
