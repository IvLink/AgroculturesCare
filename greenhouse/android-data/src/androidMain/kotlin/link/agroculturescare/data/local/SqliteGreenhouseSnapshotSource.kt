package link.agroculturescare.data.local

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import link.agroculturescare.greenhouse.model.GreenhouseSnapshot

class SqliteGreenhouseSnapshotSource(private val database: GreenhouseMeasurementsDatabase) : GreenhouseSnapshotSource {
    override suspend fun load(key: String): GreenhouseSnapshot? = withContext(Dispatchers.IO) {
        database.readableDatabase.query("latest_snapshots", arrayOf("payload"), "cache_key = ?",
            arrayOf(key), null, null, null).use { cursor ->
            if (cursor.moveToFirst()) GreenhouseSnapshotCodec.decode(cursor.getString(0)) else null
        }
    }

    override suspend fun store(key: String, snapshot: GreenhouseSnapshot): Unit = withContext(Dispatchers.IO) {
        require(!snapshot.isPreviousMeasurement && snapshot.telemetryFailure == null)
        val values = ContentValues().apply {
            put("cache_key", key)
            put("payload", GreenhouseSnapshotCodec.encode(snapshot))
        }
        // One atomic replacement installs the entire frame, never partially updated sensor rows.
        check(database.writableDatabase.insertWithOnConflict("latest_snapshots", null, values,
            SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }
}
