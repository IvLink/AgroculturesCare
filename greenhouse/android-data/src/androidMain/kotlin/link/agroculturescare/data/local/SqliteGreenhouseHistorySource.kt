package link.agroculturescare.data.local

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseSample
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.StoreSensorHistoryParams
import kotlin.time.Instant

class SqliteGreenhouseHistorySource(private val database: GreenhouseMeasurementsDatabase) : GreenhouseHistorySource {
    override suspend fun storeAndRead(params: StoreSensorHistoryParams): List<GreenhouseSample> = withContext(Dispatchers.IO) {
        val db = database.writableDatabase
        val scenario = if (params.origin == MeasurementOrigin.DEMO) params.scenario.name else params.sourceKey ?: "device"
        db.beginTransaction()
        try {
            db.delete("measurements", "measured_at < ?", arrayOf(params.since.toEpochMilliseconds().toString()))
            params.samples.forEach { sample ->
                if (sample.measuredAt !in params.since..params.until) return@forEach
                val values = ContentValues().apply {
                    put("origin", params.origin.name)
                    put("scenario", scenario)
                    put("metric", sample.metric.name)
                    put("measured_at", sample.measuredAt.toEpochMilliseconds())
                    sample.value?.let { put("value", it) } ?: putNull("value")
                }
                db.insertWithOnConflict("measurements", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        db.query("measurements", arrayOf("metric", "measured_at", "value"),
            "origin = ? AND scenario = ? AND measured_at >= ? AND measured_at <= ?",
            arrayOf(params.origin.name, scenario, params.since.toEpochMilliseconds().toString(), params.until.toEpochMilliseconds().toString()),
            null, null, "measured_at ASC, metric ASC").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(GreenhouseSample(
                    GreenhouseMetric.valueOf(cursor.getString(0)),
                    Instant.fromEpochMilliseconds(cursor.getLong(1)),
                    if (cursor.isNull(2)) null else cursor.getDouble(2),
                ))
            }
        }
    }
}
