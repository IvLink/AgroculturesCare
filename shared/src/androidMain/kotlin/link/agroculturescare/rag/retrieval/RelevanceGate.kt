package link.agroculturescare.rag.retrieval

import link.agroculturescare.rag.rerank.RerankResult

/**
 * RELEVANT / NOT_RELEVANT. Портировано из MiniRag (minirag.retrieval.gateRelevant).
 *
 * Решение уже принято reranker'ом — `accepted` выставлен по откалиброванному порогу. Отдельный
 * шаг нужен, чтобы это решение было видимой стадией пайплайна, а не спрятанной фильтрацией
 * внутри инструмента.
 *
 * Здесь же обрабатывается и «вопрос вообще не про этот документ»: у постороннего запроса тоже
 * есть «лучший» кандидат, но его score не дотягивает до порога, и наверх уходит пустой список.
 */
fun gateRelevant(results: List<RerankResult>): List<RerankResult> = results.filter { it.accepted }
