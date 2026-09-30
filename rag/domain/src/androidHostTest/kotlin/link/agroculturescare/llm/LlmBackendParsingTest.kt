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
    fun `reads every backend`() {
        assertEquals(LlmBackend.CPU, llmBackendOf("CPU"))
        assertEquals(LlmBackend.GPU, llmBackendOf("GPU"))
        assertEquals(LlmBackend.AUTO, llmBackendOf("AUTO"))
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

/**
 * Таблица решений «на чём считать». Три входа сходятся в два исхода, и главное свойство здесь —
 * асимметрия: AUTO отступает на CPU, а явно выбранный GPU не отступает никогда.
 */
class LlmBackendResolutionTest {

    @Test
    fun `auto takes the gpu when opencl is there`() {
        assertEquals(LlmBackend.GPU, resolveLlmBackend(LlmBackend.AUTO, openClAvailable = true))
    }

    /** Эмулятор: OpenCL нет вовсе. Приложение обязано работать, а не падать. */
    @Test
    fun `auto falls back to the cpu without opencl`() {
        assertEquals(LlmBackend.CPU, resolveLlmBackend(LlmBackend.AUTO, openClAvailable = false))
    }

    /**
     * Явный GPU не переигрывается даже когда OpenCL не видно. Молчаливый откат превратил бы
     * «зелёный прогон на GPU» в строчку, которая ничего не значит, — а замеры бэкендов держатся
     * ровно на том, что этого не происходит.
     */
    @Test
    fun `explicit gpu is never downgraded`() {
        assertEquals(LlmBackend.GPU, resolveLlmBackend(LlmBackend.GPU, openClAvailable = false))
    }

    @Test
    fun `explicit cpu ignores an available gpu`() {
        assertEquals(LlmBackend.CPU, resolveLlmBackend(LlmBackend.CPU, openClAvailable = true))
    }

    @Test
    fun `never returns auto`() {
        for (mode in LlmBackend.entries) {
            for (available in listOf(true, false)) {
                assertTrue(
                    resolveLlmBackend(mode, available) != LlmBackend.AUTO,
                    "resolveLlmBackend($mode, $available) вернул AUTO — дальше по коду это ошибка"
                )
            }
        }
    }
}
