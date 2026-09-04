package link.agroculturescare.rag.retrieval

import link.agroculturescare.rag.model.RetrievedDocument

/**
 * Порог косинусного расстояния ObjectBox, выше которого фрагмент считается нерелевантным.
 *
 * Получен замером, а не на глаз (см. RelevanceDistanceProbeTest — он печатает реальные
 * дистанции и его можно перепрогнать):
 *
 * - запросы по темам документа: 0.0825 … 0.1324
 * - запросы не по документу: 0.1828 (рецепт борща), 0.1968 (настройка роутера), 0.2240 (мнемоника)
 *
 * Между 0.1324 и 0.1828 — пустой зазор; 0.15 стоит примерно в его середине. Выборка небольшая
 * (9 запросов, 433 чанка одного справочника), поэтому порог — рабочая оценка, а не константа
 * на все времена: при смене эмбеддера или корпуса его нужно перемерить тем же тестом.
 *
 * Это дешёвая замена cross-encoder gate из MiniRag (там reranker + откалиброванный
 * RELEVANCE_THRESHOLD): расстояние по эмбеддингу — сигнал заметно слабее, чем cross-encoder,
 * он ловит «совсем не та тема», но не отличит близкую-но-не-ту болезнь от нужной.
 */
const val RELEVANCE_MAX_DISTANCE = 0.15

/**
 * Отсекает фрагменты, до которых слишком далеко. Пустой результат — это не сбой, а честный
 * ответ «релевантного нет»: [buildContext] превратит его в [NO_RELEVANT_CONTEXT_MESSAGE], и
 * модель получит явный сигнал вместо мусорных фрагментов, по которым она начинает гадать
 * (или бесконечно повторять один и тот же поиск — см. docs/rag-cross-contamination.md).
 */
fun gateRelevant(
    documents: List<RetrievedDocument>,
    maxDistance: Double = RELEVANCE_MAX_DISTANCE
): List<RetrievedDocument> = documents.filter { it.distance <= maxDistance }
