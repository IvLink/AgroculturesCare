package link.agroculturescare.web.model

/**
 * recency: "d" (сутки) / "w" (неделя) / "m" (месяц) — фильтр свежести результатов Google
 * (см. WebSearchRepository). null или неизвестное значение -> репозиторий сам выбирает дефолт.
 */
data class SearchWebParams(
    val query: String,
    val recency: String? = null,
    val maxResults: Int = 5
)
