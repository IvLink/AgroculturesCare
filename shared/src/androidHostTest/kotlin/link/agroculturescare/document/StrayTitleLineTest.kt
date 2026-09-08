package link.agroculturescare.document

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/*
 * Все пары «строка + следующая строка» — дословно из bolezni-tomat.pdf, страницы названы в
 * комментариях. Выдуманных здесь нет: эвристика ловит именно особенности вёрстки этого документа.
 */
class StrayTitleLineTest {

    /*
     * Страница 22. Ложное срабатывание, из-за которого запись «Бурая пятнистость пасленовых»
     * осталась без раздела «Возбудитель болезни», а в её «Симптомы» попал чужой текст про мокрую
     * бактериальную гниль: середина предложения уехала в названия записей.
     *
     * Раньше проверка смотрела на первую БУКВУ следующей строки, пропуская скобку, и находила «С»
     * из «°С» — заглавную.
     */
    @Test
    fun doesNotTakeTheMiddleOfASentenceForATitle() {
        assertFalse(
            looksLikeStrayTitleLine(
                trimmed = "Заражение и спороношение гриба происходят в периоды теплой",
                nextNonBlankLine = "(24–29°С) и дождливой или влажной погоды. Затем споры гриба"
            ),
            "Строка продолжается скобкой — это одно предложение, а не заголовок записи"
        )
    }

    /*
     * Страница 22, четырьмя строками ниже. Настоящий «уехавший» заголовок записи: за ним идут
     * подписи к иллюстрациям. Его ловить обязаны, иначе запись останется без названия.
     */
    @Test
    fun stillCatchesARealEntryTitle() {
        assertTrue(
            looksLikeStrayTitleLine(
                trimmed = "Бурая пятнистость пасленовых",
                nextNonBlankLine = "Повреждения на листьях сеянцев."
            )
        )
    }

    /** Страница 29: короткое название — такой же валидный заголовок, длина ничего не решает. */
    @Test
    fun catchesAOneWordTitle() {
        assertTrue(looksLikeStrayTitleLine(trimmed = "Столбур", nextNonBlankLine = "Симптомы:"))
    }

    /** Перенос предложения продолжается строчной буквой — это не заголовок. */
    @Test
    fun doesNotTakeAWrappedSentenceForATitle() {
        assertFalse(
            looksLikeStrayTitleLine(
                trimmed = "Вирус передается полуперсистентно белокрылкой",
                nextNonBlankLine = "тепличной."
            )
        )
    }
}
