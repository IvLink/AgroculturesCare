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
/**
 * page/section/title — метаданные чанка документа (см. document/model/DocumentChunk.kt).
 * Хранятся рядом с вектором не «на будущее», а потому что без них retrieval-слой не может
 * ни разделить контекст по записям (buildContext), ни ограничить выдачу по разделам
 * (capPerSection) — а без этого LLM склеивает факты разных болезней в один ответ
 * (см. docs/rag-cross-contamination.md).
 */
@Entity
data class EmbeddingRecord(
    @Id var id: Long = 0,
    var label: String = "",
    var page: Int = 0,
    var section: String? = null,
    var title: String? = null,
    @HnswIndex(dimensions = EMBEDDING_DIMENSIONS.toLong(), distanceType = VectorDistanceType.COSINE)
    var vector: FloatArray? = null
)
