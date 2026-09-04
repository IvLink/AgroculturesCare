package link.agroculturescare.document

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import link.agroculturescare.document.model.DocumentChunk

/**
 * Отсев страничного мусора: колонтитулов и типографских шкал, которые попадали в индекс наравне
 * с содержанием и занимали место в контексте (см. docs/rag-cross-contamination.md).
 */
class PageFurnitureTest {

    private fun chunk(text: String, section: String? = null) =
        DocumentChunk(id = 0, page = 1, text = text, section = section, title = "Фитофтороз")

    /** Дословно со страницы 17 реального справочника. */
    @Test
    fun dropsRealPageFooterWithColorBars() {
        val furniture = chunk(
            "Грибные\nболезни\nseminis.com 17\n24 C / 57 Y 50 C / 100 Y 59 C / 100 Y\n" +
                "7K 68C / 100Y / 24K 95C / 100Y / 27K 100C / 61Y / 61K"
        )

        assertTrue(isPageFurniture(furniture), "Колонтитул с цветовыми шкалами должен отсеиваться")
    }

    @Test
    fun keepsRealCaptionBlock() {
        val caption = chunk(
            "Серая гниль\nСерые зоны спороношения гриба на поверхности пораженного участка на " +
                "стебле. Беловатые кольца, являющиеся признаком ботритиозной пятнистости плодов томата."
        )

        assertFalse(isPageFurniture(caption), "Подписи к фото — это содержание, их удалять нельзя")
    }

    @Test
    fun keepsOrdinaryEntryText() {
        val content = chunk("Возбудитель болезни: Phytophthora infestans. Описаны четыре расы.")

        assertFalse(isPageFurniture(content))
    }

    /**
     * Текст под заголовком раздела — содержание записи, даже если он почти весь из чисел
     * (дозировки, температуры, сроки).
     */
    @Test
    fun neverDropsTextUnderASection() {
        val numeric = chunk("2 л/га, 300 л/га, 10–30 °C, 24 ч", section = "Меры борьбы")

        assertFalse(isPageFurniture(numeric))
    }

    @Test
    fun dropsEmptyChunk() {
        assertTrue(isPageFurniture(chunk("   \n  ")))
    }
}
