package link.agroculturescare.rag.retrieval

import link.agroculturescare.rag.model.RetrievedDocument

/**
 * В скольких верхних фрагментах ищем доминирующую запись.
 *
 * Пять — примерно объём итогового контекста: считать по всему пулу нет смысла (хвост состоит из
 * случайных соседей), считать по двум-трём — мало, чтобы отличить лидера от шума.
 */
private const val DOMINANCE_WINDOW = 5

/**
 * Оставляет фрагменты только той записи справочника, которая доминирует в верхней части выдачи.
 *
 * Зачем: справочник описывает десятки болезней одинаковыми разделами, и поиск честно возвращает
 * похожие разделы соседних болезней. Попадая в контекст, они пересказывались моделью как факты о
 * запрошенной болезни (см. docs/rag-cross-contamination.md).
 *
 * Отбор по КОЛИЧЕСТВУ фрагментов, а не по верхним местам: после слияния векторного и лексического
 * поиска ([fuseByRank]) списки чередуются, и в первых трёх местах могут оказаться три РАЗНЫЕ
 * записи. Замерено на вопросе про чёрную ножку: верх выглядел как «Опробковение / Выпревание /
 * Сухая гниль», нужная запись была одна из трёх, и модель выбрала не ту. При этом по количеству
 * нужная запись уверенно лидировала (3 фрагмента из 5 против одного у каждой чужой).
 *
 * Ничья сохраняется целиком: если две записи набрали поровну, вопрос действительно задел обе.
 */
fun keepTopEntries(
    documents: List<RetrievedDocument>,
    dominanceWindow: Int = DOMINANCE_WINDOW
): List<RetrievedDocument> {
    if (documents.isEmpty()) return documents

    val counts = documents.take(dominanceWindow).groupingBy { it.title }.eachCount()
    val leadingCount = counts.values.max()
    val leadingTitles = counts.filterValues { it == leadingCount }.keys

    return documents.filter { it.title in leadingTitles }
}
