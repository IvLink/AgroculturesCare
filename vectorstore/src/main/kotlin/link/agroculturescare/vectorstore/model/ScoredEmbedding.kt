package link.agroculturescare.vectorstore.model

data class ScoredEmbedding(
    val text: String,
    val distance: Double
)
