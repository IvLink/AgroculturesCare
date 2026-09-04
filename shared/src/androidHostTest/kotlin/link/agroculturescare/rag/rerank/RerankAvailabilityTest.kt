package link.agroculturescare.rag.rerank

import kotlin.test.Test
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
