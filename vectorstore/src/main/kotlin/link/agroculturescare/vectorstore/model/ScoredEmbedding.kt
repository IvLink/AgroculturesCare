package link.agroculturescare.vectorstore.model

data class ScoredEmbedding(
    val id: Long = 0,
    val text: String,
    val distance: Double,
    val page: Int = 0,
    val section: String? = null,
    val title: String? = null
)
