package link.agroculturescare.data.local

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationWindowQuery
import link.agroculturescare.history.model.SaveObservationParams
import link.agroculturescare.history.model.ObservationResult
import kotlin.time.Instant

/** Metadata and owned thumbnails share one serialized, crash-recoverable storage boundary. */
class SqliteHistoryLocalSource(
    private val database: ObservationsDatabase,
    private val imageDirectory: File,
) : HistoryLocalSource {
    private val mutex = Mutex()
    private var initialized = false
    private val idPattern = Regex("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")
    private val columns = arrayOf("id", "captured_at", "result", "confidence", "model_id", "disease_id", "disease_name")

    override suspend fun load(query: ObservationWindowQuery): List<Observation> = access { db ->
        require(query.limit in 1..200)
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        query.fromInclusive?.let { clauses += "captured_at >= ?"; args += it.toEpochMilliseconds().toString() }
        query.untilExclusive?.let { clauses += "captured_at < ?"; args += it.toEpochMilliseconds().toString() }
        query.result?.let { clauses += "result = ?"; args += it.name }
        db.query("observations", columns, clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND "),
            args.toTypedArray(), null, null, "captured_at DESC, id DESC", query.limit.toString()).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.observation()) }
        }
    }

    override suspend fun save(params: SaveObservationParams): Observation = access { db ->
        val observation = params.observation
        require(idPattern.matches(observation.id))
        // Retries for one capture must neither duplicate metadata nor replace its original pixels.
        find(db, observation.id)?.let { return@access it }
        val image = image(observation.id, ".jpg")
        val part = image(observation.id, ".part")
        try {
            part.outputStream().use { output ->
                output.write(params.thumbnailJpeg)
                output.fd.sync()
            }
            currentCoroutineContext().ensureActive()
            check(part.renameTo(image)) { "Cannot install observation thumbnail" }
            val values = ContentValues().apply {
                put("id", observation.id)
                put("captured_at", observation.capturedAt.toEpochMilliseconds())
                put("result", observation.result.name)
                observation.confidence?.let { put("confidence", it) } ?: putNull("confidence")
                put("model_id", observation.modelId)
                put("disease_id", observation.diseaseId)
                put("disease_name", observation.diseaseName)
            }
            db.insertOrThrow("observations", null, values)
            observation
        } catch (failure: Throwable) {
            part.delete()
            // An inserted row owns the image even if cancellation arrives immediately afterwards.
            if (find(db, observation.id) == null) image.delete()
            throw failure
        }
    }

    override suspend fun delete(id: String): Unit = access { db ->
        require(idPattern.matches(id))
        val image = image(id, ".jpg")
        val trash = image(id, ".trash")
        if (image.exists()) check(image.renameTo(trash)) { "Cannot remove observation thumbnail" }
        try {
            currentCoroutineContext().ensureActive()
            db.delete("observations", "id = ?", arrayOf(id))
        } catch (failure: Throwable) {
            if (trash.exists()) check(trash.renameTo(image)) { "Cannot restore observation thumbnail" }
            throw failure
        }
        check(!trash.exists() || trash.delete()) { "Cannot clean removed observation thumbnail" }
    }

    override suspend fun thumbnail(id: String): ByteArray? = access { db ->
        require(idPattern.matches(id))
        if (find(db, id) == null) null else image(id, ".jpg").takeIf { it.isFile }?.readBytes()
    }

    private suspend fun <T> access(block: suspend (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(imageDirectory.isDirectory || imageDirectory.mkdirs()) { "Cannot create observation image storage" }
            val db = database.writableDatabase
            if (!initialized) {
                recoverOwnedFiles(db)
                initialized = true
            }
            block(db)
        }
    }

    private suspend fun recoverOwnedFiles(db: SQLiteDatabase) {
        imageDirectory.listFiles().orEmpty().forEach { file ->
            currentCoroutineContext().ensureActive()
            val id = file.name.substringBeforeLast('.')
            if (!idPattern.matches(id) || !file.isFile) return@forEach
            when (file.extension) {
                "part" -> check(file.delete())
                "jpg" -> if (find(db, id) == null) check(file.delete())
                "trash" -> if (find(db, id) != null && !image(id, ".jpg").exists()) {
                    check(file.renameTo(image(id, ".jpg")))
                } else check(file.delete())
            }
        }
    }

    private fun image(id: String, suffix: String) = File(imageDirectory, id + suffix)

    private fun find(db: SQLiteDatabase, id: String): Observation? =
        db.query("observations", columns, "id = ?", arrayOf(id), null, null, null).use { cursor ->
            if (cursor.moveToFirst()) cursor.observation() else null
        }

    private fun Cursor.observation() = Observation(
        id = getString(0), capturedAt = Instant.fromEpochMilliseconds(getLong(1)),
        result = ObservationResult.valueOf(getString(2)),
        confidence = if (isNull(3)) null else getFloat(3), modelId = getString(4),
        diseaseId = if (isNull(5)) null else getString(5),
        diseaseName = if (isNull(6)) null else getString(6),
    )
}
