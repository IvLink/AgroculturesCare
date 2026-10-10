package link.agroculturescare.scan

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.UUID
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.local.ObservationsDatabase
import link.agroculturescare.data.local.SqliteHistoryLocalSource
import link.agroculturescare.data.repository.HistoryRepository
import link.agroculturescare.domain.usecase.SaveObservationUseCase
import kotlin.coroutines.EmptyCoroutineContext

/** Each test owns an actual on-disk DB and image directory, never the app's production history. */
internal class AnalyzerHistoryTestStorage(context: Context) : AutoCloseable {
    private val root = File(context.cacheDir, "qa-analyzer-history-${UUID.randomUUID()}").apply {
        check(mkdirs()) { "Cannot create isolated analyzer test storage" }
    }
    private val isolatedContext = IsolatedDatabaseContext(context, root)
    val images = File(root, "images")
    var database = ObservationsDatabase(isolatedContext, "qa.db")
        private set
    var source = SqliteHistoryLocalSource(database, images)
        private set
    val save = SaveObservationUseCase(HistoryRepository(source), EmptyCoroutineContext, DefaultExceptionsResolver())

    fun reopen() {
        database.close()
        database = ObservationsDatabase(isolatedContext, "qa.db")
        source = SqliteHistoryLocalSource(database, images)
    }

    override fun close() {
        database.close()
        check(root.deleteRecursively()) { "Cannot remove isolated analyzer test storage" }
    }

    private class IsolatedDatabaseContext(base: Context, private val directory: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String): File = File(directory, name)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, SQLiteDatabase.CREATE_IF_NECESSARY)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        override fun deleteDatabase(name: String): Boolean = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
    }
}
