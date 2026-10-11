package link.agroculturescare.di

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
import link.agroculturescare.core.android.resources.ResourceOwner
import link.agroculturescare.data.local.HistoryLocalSource
import link.agroculturescare.data.local.ObservationsDatabase
import link.agroculturescare.data.local.ObservationsDatabaseProvider
import link.agroculturescare.data.local.SqliteHistoryLocalSource
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
internal class HistoryAndroidDataModuleTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `when graph and source resolve then owner binding database and image storage stay lazy`() {
        val application = SandboxContext(RuntimeEnvironment.getApplication(), temporary.root)
        val incoming = IncomingContext(application)
        val resources = ResourceOwner()
        var ownerResolutions = 0
        val graph = koinApplication {
            androidContext(incoming)
            modules(module { single { ownerResolutions++; resources } }, historyAndroidDataModule)
        }
        try {
            assertEquals(0, ownerResolutions)
            assertEquals(0, incoming.applicationRequests)
            assertEquals(0, application.databaseOpens)
            assertEquals(0, application.filesRequests)

            val source = graph.koin.get<HistoryLocalSource>()
            assertIs<SqliteHistoryLocalSource>(source)
            assertSame(source, graph.koin.get<HistoryLocalSource>())
            val database = graph.koin.get<ObservationsDatabase>()
            assertSame(database, graph.koin.get<ObservationsDatabase>())
            assertEquals(1, ownerResolutions)
            assertEquals(1, incoming.applicationRequests)
            assertEquals(1, application.filesRequests)
            assertEquals(0, application.databaseOpens)
            assertEquals(emptyList(), application.requestedDatabaseNames)
            assertFalse(File(temporary.root, "files/phone-observations").exists())
            assertEquals(emptyList(), temporary.root.listFiles().orEmpty().toList())
        } finally {
            try { graph.close() } finally { resources.close() }
        }
    }

    @Test
    fun `when production graph closes then database stays open until explicit resource owner closes`() {
        val application = SandboxContext(RuntimeEnvironment.getApplication(), temporary.root)
        val incoming = IncomingContext(application)
        val resources = ResourceOwner()
        val graph = koinApplication {
            androidContext(incoming)
            // No global Koin instance, app runtime, model graph, or production storage is started.
            modules(module { single { resources } }, historyAndroidDataModule)
        }
        try {
            graph.koin.get<HistoryLocalSource>()
            val database = graph.koin.get<ObservationsDatabase>()
            val opened = database.writableDatabase
            assertSame(opened, database.writableDatabase)
            assertEquals(File(temporary.root, "phone-observations.db").absolutePath, opened.path)
            assertEquals(listOf("phone-observations.db"), application.requestedDatabaseNames)
            // API 33 SQLiteOpenHelper opens via SQLiteDatabase.OpenParams, bypassing
            // Context.openOrCreateDatabase; the real path/handle proves creation.
            assertTrue(File(opened.path).isFile)
            assertTrue(opened.isOpen)
            assertFalse(File(temporary.root, "files/phone-observations").exists())

            graph.close()
            assertTrue(opened.isOpen, "Feature DI must not attach a database onClose callback")
            resources.close()
            assertFalse(opened.isOpen, "The provider must register the actual database with ResourceOwner")
            resources.close()
            assertFalse(opened.isOpen)
        } finally {
            try { graph.close() } finally { resources.close() }
        }
    }

    @Test
    fun `when provider captures application context then later creation never reads original UI context`() {
        val application = SandboxContext(RuntimeEnvironment.getApplication(), temporary.root)
        val incoming = IncomingContext(application)
        val resources = ResourceOwner()
        try {
            val provider = ObservationsDatabaseProvider(incoming, resources)
            assertEquals(1, incoming.applicationRequests)
            assertEquals(0, application.databaseOpens)
            incoming.application = object : ContextWrapper(null) {
                override fun getApplicationContext(): Context = error("Original UI context was retained")
            }

            val database = provider.create()
            assertEquals(0, application.databaseOpens)
            val opened = database.writableDatabase
            assertEquals(File(temporary.root, "phone-observations.db").absolutePath, opened.path)
            assertEquals(1, incoming.applicationRequests)
            resources.close()
            assertFalse(opened.isOpen)
        } finally {
            resources.close()
        }
    }

    /** The application stand-in keeps both DB and thumbnail paths out of application storage. */
    private class SandboxContext(base: Context, private val directory: File) : ContextWrapper(base) {
        var databaseOpens = 0
            private set
        var filesRequests = 0
            private set
        val requestedDatabaseNames = mutableListOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String): File {
            requestedDatabaseNames += name
            return File(directory, name)
        }
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            open(name, factory, null)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
            open(name, factory, errorHandler)
        private fun open(name: String, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase {
            databaseOpens++
            return SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }
        override fun deleteDatabase(name: String): Boolean = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
        override fun getFilesDir(): File {
            filesRequests++
            return File(directory, "files")
        }
    }

    private class IncomingContext(var application: Context) : ContextWrapper(application) {
        var applicationRequests = 0
            private set
        override fun getApplicationContext(): Context {
            applicationRequests++
            return application
        }
        override fun getDatabasePath(name: String): File = error("Database must use application context")
    }
}
