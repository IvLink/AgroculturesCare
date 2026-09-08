package link.agroculturescare.rag.model

import kotlinx.serialization.Serializable

/**
 * Фрагмент, отобранный для контекста.
 *
 * [relevance] — нормализованный (sigmoid) score cross-encoder'а, в той же шкале, что и порог
 * принятия. Косинусной дистанции здесь нет намеренно: часть кандидатов приходит из лексического
 * поиска и дистанции не имеет, а после переоценки порядок задаёт именно cross-encoder.
 */
@Serializable
data class RetrievedDocument(
    val id: Long = 0,
    val text: String,
    val relevance: Float,
    val page: Int = 0,
    val section: String? = null,
    val title: String? = null
)
