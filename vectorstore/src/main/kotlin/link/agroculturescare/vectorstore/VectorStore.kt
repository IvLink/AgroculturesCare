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

    fun put(label: String, vector: FloatArray): Long =
        box.put(EmbeddingRecord(label = label, vector = vector))

    fun findNearest(queryVector: FloatArray, maxResults: Int = 5): List<ScoredEmbedding> {
        val query = box.query(EmbeddingRecord_.vector.nearestNeighbors(queryVector, maxResults)).build()
        return query.use {
            it.findWithScores().map { result -> ScoredEmbedding(text = result.get().label, distance = result.score) }
        }
    }

    fun close() {
        boxStore.close()
    }
}
