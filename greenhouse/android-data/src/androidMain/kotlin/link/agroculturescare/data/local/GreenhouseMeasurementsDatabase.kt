package link.agroculturescare.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class GreenhouseMeasurementsDatabase(context: Context, name: String = "greenhouse-measurements.db") :
    SQLiteOpenHelper(context.applicationContext, name, null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE measurements (
            origin TEXT NOT NULL, scenario TEXT NOT NULL, metric TEXT NOT NULL,
            measured_at INTEGER NOT NULL, value REAL,
            PRIMARY KEY(origin, scenario, metric, measured_at))""")
        db.execSQL("CREATE INDEX measurements_time ON measurements(measured_at)")
        createSnapshotTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createSnapshotTable(db)
    }

    private fun createSnapshotTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE latest_snapshots (cache_key TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL)")
    }
}
