package link.agroculturescare.vectorstore

import android.content.Context
import io.objectbox.Box
import io.objectbox.BoxStore
import link.agroculturescare.vectorstore.model.ScoredEmbedding

class VectorStore(context: Context, dbName: String = "vectorstore") {

    private val boxStore: BoxStore = MyObjectBox.builder()
        .androidContext(context.applicationContext)
        .name(dbName)
        .build()

    private val box: Box<EmbeddingRecord> = boxStore.boxFor(EmbeddingRecord::class.java)

    fun put(
        label: String,
        vector: FloatArray,
        page: Int = 0,
        section: String? = null,
        title: String? = null
    ): Long = box.put(
        EmbeddingRecord(label = label, page = page, section = section, title = title, vector = vector)
    )

    fun findNearest(queryVector: FloatArray, maxResults: Int = 5): List<ScoredEmbedding> {
        val query = box.query(EmbeddingRecord_.vector.nearestNeighbors(queryVector, maxResults)).build()
        return query.use {
            it.findWithScores().map { result ->
                val record = result.get()
                ScoredEmbedding(
                    text = record.label,
                    distance = result.score,
                    page = record.page,
                    section = record.section,
                    title = record.title
                )
            }
        }
    }

    fun close() {
        boxStore.close()
    }
}
