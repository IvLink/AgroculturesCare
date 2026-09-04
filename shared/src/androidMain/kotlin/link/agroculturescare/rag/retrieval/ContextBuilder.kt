package link.agroculturescare.rag.retrieval

import link.agroculturescare.rag.model.RetrievedDocument

const val NO_RELEVANT_CONTEXT_MESSAGE = "Поиск не нашёл релевантной информации в базе знаний."

/**
 * Портировано из MiniRag (minirag.retrieval.ContextBuilder) — там это уже стабильно работает.
 *
 * Смысл маркеров и разделителя: справочник описывает десятки болезней одинаковыми по названию
 * разделами ("Возбудитель болезни", "Симптомы", "Меры борьбы"). Если склеить найденные чанки
 * просто через пустую строку, LLM видит один сплошной текст и приписывает факты одной болезни
 * другой — ровно это и наблюдалось до порта этого файла (модель называла возбудителями
 * фитофтороза вирус крапчатости и Pseudomonas, см. docs/rag-cross-contamination.md).
 * Явный `---` между фрагментами и `[title=...]` в шапке дают модели границы записей.
 */
fun buildContext(documents: List<RetrievedDocument>): String {
    if (documents.isEmpty()) return NO_RELEVANT_CONTEXT_MESSAGE

    return documents.joinToString(separator = "\n\n---\n\n") { document ->
        buildString {
            append("[page=${document.page}]")
            document.section?.let { section -> append(" [section=$section]") }
            document.title?.let { title -> append(" [title=$title]") }
            append("\n")
            append(document.text)
        }
    }
}
