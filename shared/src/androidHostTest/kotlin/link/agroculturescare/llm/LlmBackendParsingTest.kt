package link.agroculturescare.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Разбор LLM_BACKEND из local.properties — единственное место, где опечатка в конфиге превращается
 * в понятное сообщение, а не в голый IllegalArgumentException от `valueOf`.
 *
 * То же самое, что RerankModeParsingTest делает для RERANK_MODE, и по той же причине: значение
 * приходит из файла, который человек правит руками, а сборка после опечатки обязана сказать, где
 * именно искать.
 */
class LlmBackendParsingTest {

    @Test
    fun `reads both backends`() {
        assertEquals(LlmBackend.CPU, llmBackendOf("CPU"))
        assertEquals(LlmBackend.GPU, llmBackendOf("GPU"))
    }

    /** `LLM_BACKEND = gpu ` — обычное форматирование в properties, а не намерение сломать сборку. */
    @Test
    fun `forgives case and surrounding spaces`() {
        assertEquals(LlmBackend.GPU, llmBackendOf(" gpu "))
        assertEquals(LlmBackend.CPU, llmBackendOf("Cpu"))
    }

    @Test
    fun `names the file and the valid values on a typo`() {
        val failure = assertFailsWith<IllegalStateException> { llmBackendOf("CUDA") }

        assertTrue(failure.message.orEmpty().contains("local.properties"), "получили: ${failure.message}")
        assertTrue(failure.message.orEmpty().contains("CUDA"), "в тексте должно быть само значение: ${failure.message}")
        assertTrue(failure.message.orEmpty().contains("GPU"), "и список допустимых: ${failure.message}")
    }

    /**
     * Пустая строка — это не «бэкенд по умолчанию», а отсутствующий ключ, до которого умолчание
     * должно было отработать ещё в build-скрипте. Молча взять CPU значило бы скрыть опечатку в
     * имени свойства (`LLM_BACKEND` против `LLM_BACKENDS`).
     */
    @Test
    fun `rejects an empty value`() {
        assertFailsWith<IllegalStateException> { llmBackendOf("") }
    }
}
