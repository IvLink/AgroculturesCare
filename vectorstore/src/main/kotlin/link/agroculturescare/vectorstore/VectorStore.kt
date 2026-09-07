package link.agroculturescare.vectorstore

import android.content.Context
import io.objectbox.Box
import io.objectbox.BoxStore
import link.agroculturescare.vectorstore.model.ScoredEmbedding
import link.agroculturescare.vectorstore.model.StoredEmbedding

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
                    id = record.id,
                    text = record.label,
                    distance = result.score,
                    page = record.page,
                    section = record.section,
                    title = record.title
                )
            }
        }
    }

    /**
     * Весь корпус целиком — для лексического поиска (BM25), которому нужен доступ ко всем
     * документам, а не к ближайшим соседям. Для справочника это сотни записей, не миллионы.
     */
    fun all(): List<StoredEmbedding> = box.all.mapNotNull { record ->
        record.vector?.let { vector ->
            StoredEmbedding(
                id = record.id,
                text = record.label,
                vector = vector,
                page = record.page,
                section = record.section,
                title = record.title
            )
        }
    }

    /**
     * Сколько записей уже в базе. Нужен на старте приложения, чтобы понять, индексировали ли
     * справочник в прошлый запуск: ObjectBox переживает перезапуск, а индексация справочника —
     * это сотни forward-pass'ов эмбеддера, повторять их на каждый запуск незачем.
     */
    fun count(): Long = box.count()

    /** Чистит базу целиком — перед переиндексацией, чтобы записи не задвоились. */
    fun removeAll() {
        box.removeAll()
    }

    fun close() {
        boxStore.close()
    }
}
