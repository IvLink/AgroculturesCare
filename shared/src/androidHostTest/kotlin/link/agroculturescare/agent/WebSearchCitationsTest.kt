package link.agroculturescare.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/*
 * Ссылка — дословная из живой выдачи Google Shopping: триста символов процентного кодирования.
 * Именно её 2B-модель и не смогла переписать, выдав `%D0%BF%D1%8%D0B5%D0%B%D0%D1%8...`.
 */
private const val REAL_URL =
    "https://www.google.com/search?ib=oshop&q=%D0%BF%D1%80%D0%B5%D0%BF%D0%B0%D1%80%D0%B0%D1%82" +
        "&oq=%D0%BF%D1%80%D0%B5%D0%BF%D0%B0%D1%80%D0%B0%D1%82&gl=ua&hl=ru&sourceid=chrome"

private fun offer(title: String, url: String, details: String = "") =
    WebSearchCitations.Citation(title = title, url = url, details = details)

class WebSearchCitationsTest {

    @Test
    fun numbersOffersFromOne() {
        val citations = WebSearchCitations()

        val numbers = citations.register(
            listOf(offer("Свитч 10 г", REAL_URL, "Цена: 450 грн. Магазин: Rozetka"), offer("Курзат Р", "https://k"))
        )

        assertEquals(listOf(1, 2), numbers)
    }

    /*
     * Нумерация сквозная: за один вопрос модель ищет несколько раз (разные препараты), и вторая
     * выдача, начнись она снова с [1], перезаписала бы ссылки первой.
     */
    @Test
    fun keepsNumberingAcrossSeveralSearchesInOneRun() {
        val citations = WebSearchCitations()
        citations.register(listOf(offer("Свитч", "https://a")))

        val second = citations.register(listOf(offer("Курзат", "https://b")))

        assertEquals(listOf(2), second)
    }

    /*
     * Ради этого всё и делалось: пользователь обязан увидеть ВСЕ найденные предложения со ссылками
     * и ценами. Модель их не переписывает — на живом прогоне из четырёх у неё вышли «ROZKA»
     * вместо Rozetka и «5,000 грн» вместо цены, а ссылки ломались на третьем символе.
     */
    @Test
    fun appendsEveryOfferWithItsLinkAndPrice() {
        val citations = WebSearchCitations()
        citations.register(
            listOf(
                offer("Свитч 10 г", REAL_URL, "Цена: 450 грн. Магазин: Rozetka"),
                offer("Курзат Р", "https://shop.ua/k", "Цена: 320 грн. Магазин: Весна")
            )
        )

        val answer = citations.apply("Нашёл несколько фунгицидов.")

        assertTrue(answer.startsWith("Нашёл несколько фунгицидов."), "Проза модели остаётся: $answer")
        assertTrue(answer.contains("[Свитч 10 г]($REAL_URL) — Цена: 450 грн. Магазин: Rozetka"), answer)
        assertTrue(answer.contains("[Курзат Р](https://shop.ua/k) — Цена: 320 грн. Магазин: Весна"), answer)
    }

    /** Если модель всё же сослалась номером, читатель должен увидеть название, а не цифру. */
    @Test
    fun replacesACitationNumberWithTheNamedLink() {
        val citations = WebSearchCitations()
        citations.register(listOf(offer("Свитч 10 г", REAL_URL)))

        val answer = citations.apply("Подойдёт [1].")

        assertTrue(answer.startsWith("Подойдёт [Свитч 10 г]($REAL_URL)."), "Получили: $answer")
    }

    /** Номер, которого не было в выдаче, оставляем как есть: выдуманная ссылка хуже отсутствующей. */
    @Test
    fun leavesUnknownNumbersAlone() {
        val citations = WebSearchCitations()
        citations.register(listOf(offer("Свитч", "https://a")))

        assertTrue(citations.apply("Смотри [7]").startsWith("Смотри [7]"))
    }

    /** Поиска не было — дописывать нечего, ответ не трогаем. */
    @Test
    fun leavesTheAnswerAloneWhenNothingWasFound() {
        val answer = "Возбудитель — Phytophthora infestans."

        assertEquals(answer, WebSearchCitations().apply(answer))
    }

    @Test
    fun forgetsPreviousRun() {
        val citations = WebSearchCitations()
        citations.register(listOf(offer("Свитч", "https://a")))

        citations.runStarted()

        val answer = citations.apply("ответ")
        assertEquals("ответ", answer, "Ссылки прошлого вопроса к новому отношения не имеют")
        assertFalse(answer.contains("Свитч"))
    }
}
