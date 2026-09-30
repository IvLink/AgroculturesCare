package link.agroculturescare.rag.retrieval

import link.agroculturescare.rag.model.RetrievedDocument

/**
 * Портировано из MiniRag (capPerSection в minirag.agents.AgroKnowledgeTool).
 *
 * Капается по паре (title, section), а не по голому section: справочник переиспользует одни и те
 * же названия разделов ("Симптомы", "Меры борьбы") для каждой болезни, поэтому капание по одному
 * лишь section означало бы, что "Симптомы" болезни A и "Симптомы" болезни B делят один слот — и
 * в составном вопросе одна болезнь вытесняет другую ещё до того, как её чанк дойдёт до контекста.
 *
 * Обратная сторона той же монеты и причина, по которой это нужно здесь: без лимита на раздел
 * плоский top-N легко набирается несколькими чанками ОДНОЙ записи (или одинаковых разделов
 * разных записей), и в контекст попадает мало разных записей, но много почти одинакового текста.
 */
fun capPerSection(
    documents: List<RetrievedDocument>,
    maxPerSection: Int,
    maxTotal: Int
): List<RetrievedDocument> {
    val perSectionCount = mutableMapOf<Pair<String?, String?>, Int>()
    val selected = mutableListOf<RetrievedDocument>()

    for (document in documents) {
        if (selected.size >= maxTotal) break
        val sectionKey = document.title to document.section
        val count = perSectionCount.getOrDefault(sectionKey, 0)
        if (count >= maxPerSection) continue
        selected += document
        perSectionCount[sectionKey] = count + 1
    }

    return selected
}
