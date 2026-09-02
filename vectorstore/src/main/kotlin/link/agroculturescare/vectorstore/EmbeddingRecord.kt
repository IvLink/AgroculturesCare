package link.agroculturescare.vectorstore

import io.objectbox.annotation.Entity
import io.objectbox.annotation.HnswIndex
import io.objectbox.annotation.Id
import io.objectbox.annotation.VectorDistanceType

const val EMBEDDING_DIMENSIONS = 384

/**
 * Векторы приходят из MultilingualE5Embedder уже L2-нормализованными
 * (shared/embeddings/MultilingualE5Embedder.kt), поэтому COSINE и DOT_PRODUCT дали бы одинаковый
 * порядок результатов — берём COSINE как более привычную метрику для semantic search.
 */
@Entity
data class EmbeddingRecord(
    @Id var id: Long = 0,
    var label: String = "",
    @HnswIndex(dimensions = EMBEDDING_DIMENSIONS.toLong(), distanceType = VectorDistanceType.COSINE)
    var vector: FloatArray? = null
)
