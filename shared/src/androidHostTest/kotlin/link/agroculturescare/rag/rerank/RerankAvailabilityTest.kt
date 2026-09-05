package link.agroculturescare.rag.rerank

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val GB = 1024L * 1024 * 1024

/**
 * Таблица решений «включать ли cross-encoder».
 *
 * Числа не выдуманы: 5.65 ГБ — это POCO F3, на котором связка Gemma + reranker была убита
 * системным lowmemorykiller'ом дважды (см. docs/rag-cross-contamination.md), и именно этот случай
 * автоматика обязана распознавать.
 */
class RerankAvailabilityTest {

    @Test
    fun `off wins over everything`() {
        assertFalse(shouldRerank(RerankMode.OFF, totalMemoryBytes = 16 * GB, modelExists = true))
    }

    @Test
    fun `on ignores device memory`() {
        assertTrue(shouldRerank(RerankMode.ON, totalMemoryBytes = 2 * GB, modelExists = true))
    }

    /** Без файла модели включать нечего — даже принудительно. */
    @Test
    fun `missing model file disables every mode`() {
        assertFalse(shouldRerank(RerankMode.ON, totalMemoryBytes = 16 * GB, modelExists = false))
        assertFalse(shouldRerank(RerankMode.AUTO, totalMemoryBytes = 16 * GB, modelExists = false))
    }

    @Test
    fun `auto refuses the phone where the pair was killed`() {
        val pocoF3 = 5654748L * 1024
        assertFalse(shouldRerank(RerankMode.AUTO, totalMemoryBytes = pocoF3, modelExists = true))
    }

    @Test
    fun `auto allows a device above the bar`() {
        assertTrue(shouldRerank(RerankMode.AUTO, totalMemoryBytes = 8 * GB, modelExists = true))
        assertTrue(shouldRerank(RerankMode.AUTO, totalMemoryBytes = 12 * GB, modelExists = true))
    }
}

/**
 * Разбор RERANK_MODE из local.properties. Единственное место, где опечатка в конфиге превращается
 * в понятное сообщение, а не в голый IllegalArgumentException.
 */
class RerankModeParsingTest {

    @Test
    fun `reads every valid mode`() {
        assertEquals(RerankMode.OFF, rerankModeOf("OFF"))
        assertEquals(RerankMode.ON, rerankModeOf("ON"))
        assertEquals(RerankMode.AUTO, rerankModeOf("AUTO"))
    }

    /** `RERANK_MODE = off ` — обычное форматирование в properties, а не намерение сломать сборку. */
    @Test
    fun `forgives case and surrounding spaces`() {
        assertEquals(RerankMode.OFF, rerankModeOf("  off "))
        assertEquals(RerankMode.AUTO, rerankModeOf("Auto"))
    }

    @Test
    fun `names the file and the valid values on a typo`() {
        val failure = assertFailsWith<IllegalStateException> { rerankModeOf("OFFF") }

        assertTrue(failure.message.orEmpty().contains("local.properties"), "получили: ${failure.message}")
        assertTrue(failure.message.orEmpty().contains("OFFF"), "в тексте должно быть само значение: ${failure.message}")
        assertTrue(failure.message.orEmpty().contains("AUTO"), "и список допустимых: ${failure.message}")
    }

    @Test
    fun `rejects an empty value`() {
        assertFailsWith<IllegalStateException> { rerankModeOf("") }
    }
}
