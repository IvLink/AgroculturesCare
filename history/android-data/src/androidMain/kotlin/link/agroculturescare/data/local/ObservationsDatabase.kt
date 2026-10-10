package link.agroculturescare.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class ObservationsDatabase(context: Context, name: String = "phone-observations.db") :
    SQLiteOpenHelper(context.applicationContext, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE observations (
            id TEXT PRIMARY KEY NOT NULL, captured_at INTEGER NOT NULL, result TEXT NOT NULL,
            confidence REAL, model_id TEXT NOT NULL, disease_id TEXT, disease_name TEXT)""")
        db.execSQL("CREATE INDEX observations_date ON observations(captured_at DESC, id DESC)")
        db.execSQL("CREATE INDEX observations_result_date ON observations(result, captured_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported observations migration: $oldVersion -> $newVersion")
    }
}
