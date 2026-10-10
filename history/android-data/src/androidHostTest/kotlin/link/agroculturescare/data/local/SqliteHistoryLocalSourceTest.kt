package link.agroculturescare.data.local

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import link.agroculturescare.history.model.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Real on-disk SQLiteOpenHelper and file IO, with no classifier or image decoder involved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.LEGACY)
internal class SqliteHistoryLocalSourceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val capturedAt = Instant.parse("2026-10-09T10:00:00.123Z")
    private val all = ObservationWindowQuery(null, null, null, 200)

    @Test
    fun metadataAndExactThumbnailBytesSurviveClosingAndReopeningDiskDatabase() = withDatabase { context, name, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val candidate = observation(1, result = ObservationResult.DISEASE_CANDIDATE)
        val rejected = observation(2, time = capturedAt + 1.minutes, result = ObservationResult.INPUT_REJECTED, confidence = null)
        val candidatePixels = pixels(17)
        val rejectedPixels = pixels(83)
        assertEquals(candidate, source.save(SaveObservationParams(candidate, candidatePixels)))
        assertEquals(rejected, source.save(SaveObservationParams(rejected, rejectedPixels)))
        assertTrue(File(images, candidate.id + ".jpg").isFile)
        assertContentEquals(candidatePixels, File(images, candidate.id + ".jpg").readBytes())

        database.close()
        ObservationsDatabase(context, name).use { reopened ->
            val restored = SqliteHistoryLocalSource(reopened, images)
            assertEquals(listOf(rejected, candidate), restored.load(all))
            assertContentEquals(candidatePixels, restored.thumbnail(candidate.id))
            assertContentEquals(rejectedPixels, restored.thumbnail(rejected.id))
            assertEquals(setOf(candidate.id + ".jpg", rejected.id + ".jpg"), fileNames(images))
        }
    }

    @Test
    fun stableIdRetryReturnsOriginalMetadataAndDoesNotReplaceOriginalPixelsEvenAfterReopen() = withDatabase { context, name, database, images ->
        val original = observation(3, result = ObservationResult.DISEASE_CANDIDATE)
        val originalPixels = pixels(29)
        val source = SqliteHistoryLocalSource(database, images)
        source.save(SaveObservationParams(original, originalPixels))
        val retry = original.copy(capturedAt = capturedAt + 10.minutes, result = ObservationResult.HEALTHY,
            confidence = 0.125f, modelId = "different-retry-model", diseaseId = null, diseaseName = null)
        assertEquals(original, source.save(SaveObservationParams(retry, pixels(91))))
        assertEquals(listOf(original), source.load(all))
        assertContentEquals(originalPixels, source.thumbnail(original.id))

        database.close()
        ObservationsDatabase(context, name).use { reopened ->
            val restored = SqliteHistoryLocalSource(reopened, images)
            assertEquals(original, restored.save(SaveObservationParams(retry, pixels(67))))
            assertEquals(listOf(original), restored.load(all))
            assertContentEquals(originalPixels, restored.thumbnail(original.id))
            assertEquals(setOf(original.id + ".jpg"), fileNames(images))
        }
    }

    @Test
    fun concurrentSavesForOneStableIdProduceOneRowAndOneUnchangedImage() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val expected = observation(4)
        val bytes = pixels(43)
        val results = coroutineScope {
            List(12) { async(Dispatchers.Default) { source.save(SaveObservationParams(expected, bytes)) } }.awaitAll()
        }
        assertEquals(List(12) { expected }, results)
        assertEquals(listOf(expected), source.load(all))
        assertContentEquals(bytes, source.thumbnail(expected.id))
        assertEquals(setOf(expected.id + ".jpg"), fileNames(images))
    }

    @Test
    fun failedMetadataInsertCleansInstalledImageAndPartialFileAndAllowsRetry() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val expected = observation(5)
        source.load(all)
        database.writableDatabase.execSQL("""CREATE TRIGGER fail_insert BEFORE INSERT ON observations
            BEGIN SELECT RAISE(ABORT, 'fixture insert veto'); END""")
        assertFailsWith<SQLiteException> { source.save(SaveObservationParams(expected, pixels(53))) }
        assertEquals(emptyList(), source.load(all))
        assertNull(source.thumbnail(expected.id))
        assertEquals(emptySet(), fileNames(images))

        database.writableDatabase.execSQL("DROP TRIGGER fail_insert")
        assertEquals(expected, source.save(SaveObservationParams(expected, pixels(53))))
        assertEquals(listOf(expected), source.load(all))
        assertContentEquals(pixels(53), source.thumbnail(expected.id))
        assertEquals(setOf(expected.id + ".jpg"), fileNames(images))
    }

    @Test
    fun resultAndDateFiltersAreCombinedWithInclusiveLowerAndExclusiveUpperMillisecondBounds() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val until = capturedAt + 1.minutes
        val before = observation(10, capturedAt - 1.milliseconds, ObservationResult.DISEASE_CANDIDATE)
        val lower = observation(11, capturedAt, ObservationResult.DISEASE_CANDIDATE)
        val wrongResult = observation(12, capturedAt + 1.milliseconds, ObservationResult.HEALTHY)
        val last = observation(13, until - 1.milliseconds, ObservationResult.DISEASE_CANDIDATE)
        val upper = observation(14, until, ObservationResult.DISEASE_CANDIDATE)
        val after = observation(15, until + 1.milliseconds, ObservationResult.UNCERTAIN)
        listOf(upper, lower, wrongResult, after, before, last).forEach { source.save(SaveObservationParams(it, pixels(31))) }

        val filtered = ObservationWindowQuery(capturedAt, until, ObservationResult.DISEASE_CANDIDATE, 200)
        assertEquals(listOf(last, lower), source.load(filtered))
        assertEquals(listOf(last), source.load(filtered.copy(limit = 1)))
        assertEquals(listOf(last, wrongResult, lower), source.load(filtered.copy(result = null)))
        assertEquals(listOf(upper, last, lower, before), source.load(all.copy(result = ObservationResult.DISEASE_CANDIDATE)))
        assertEquals(listOf(after, upper, last, wrongResult, lower), source.load(all.copy(fromInclusive = capturedAt)))
        assertEquals(listOf(last, wrongResult, lower, before), source.load(all.copy(untilExclusive = until)))
    }

    @Test
    fun newestFirstOrderingUsesDescendingIdForTimestampTiesBeforeApplyingLimit() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val lowId = observation(20)
        val highId = observation(22)
        val midId = observation(21)
        val newer = observation(19, capturedAt + 1.milliseconds)
        listOf(midId, newer, lowId, highId).forEach { source.save(SaveObservationParams(it, pixels(47))) }
        assertEquals(listOf(newer, highId, midId, lowId), source.load(all))
        assertEquals(listOf(newer, highId), source.load(all.copy(limit = 2)))
        assertEquals(listOf(newer), source.load(all.copy(limit = 1)))
        assertEquals(listOf(newer, highId, midId, lowId), source.load(all))
    }

    @Test
    fun nullConfidenceAndZeroConfidenceAndAllResultKindsRemainDistinctAfterReopen() = withDatabase { context, name, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val expected = listOf(
            observation(30, result = ObservationResult.UNCERTAIN, confidence = null),
            observation(31, result = ObservationResult.HEALTHY, confidence = 0f),
            observation(32, result = ObservationResult.INPUT_REJECTED, confidence = null),
            observation(33, result = ObservationResult.DISEASE_CANDIDATE, confidence = 1f),
        )
        expected.forEach { source.save(SaveObservationParams(it, pixels(59))) }
        database.close()
        ObservationsDatabase(context, name).use { reopened ->
            val restored = SqliteHistoryLocalSource(reopened, images)
            assertEquals(expected.reversed(), restored.load(all))
            expected.forEach { row -> assertEquals(listOf(row), restored.load(all.copy(result = row.result))) }
            val healthy = restored.load(all.copy(result = ObservationResult.HEALTHY)).single()
            assertEquals(0f, healthy.confidence)
            assertNull(healthy.diseaseId)
            assertNull(healthy.diseaseName)
            assertNull(restored.load(all.copy(result = ObservationResult.UNCERTAIN)).single().confidence)
        }
    }

    @Test
    fun deleteRemovesOnlyRequestedMetadataAndPhotoAndRepeatedDeleteStaysDeletedAfterReopen() = withDatabase { context, name, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val removed = observation(40)
        val retained = observation(41, result = ObservationResult.DISEASE_CANDIDATE)
        source.save(SaveObservationParams(removed, pixels(61)))
        source.save(SaveObservationParams(retained, pixels(73)))

        assertEquals(Unit, source.delete(removed.id))
        assertEquals(listOf(retained), source.load(all))
        assertNull(source.thumbnail(removed.id))
        assertFalse(File(images, removed.id + ".jpg").exists())
        assertFalse(File(images, removed.id + ".trash").exists())
        assertEquals(Unit, source.delete(removed.id))
        assertEquals(listOf(retained), source.load(all))
        assertContentEquals(pixels(73), source.thumbnail(retained.id))

        database.close()
        ObservationsDatabase(context, name).use { reopened ->
            val restored = SqliteHistoryLocalSource(reopened, images)
            assertEquals(listOf(retained), restored.load(all))
            assertNull(restored.thumbnail(removed.id))
            assertEquals(setOf(retained.id + ".jpg"), fileNames(images))
        }
    }

    @Test
    fun failedMetadataDeleteRestoresStagedImageWithOriginalPixelsAndLeavesRowIntact() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val expected = observation(43)
        source.save(SaveObservationParams(expected, pixels(89)))
        database.writableDatabase.execSQL("""CREATE TRIGGER fail_delete BEFORE DELETE ON observations
            BEGIN SELECT RAISE(ABORT, 'fixture delete veto'); END""")

        assertFailsWith<SQLiteException> { source.delete(expected.id) }
        assertEquals(listOf(expected), source.load(all))
        assertContentEquals(pixels(89), source.thumbnail(expected.id))
        assertTrue(File(images, expected.id + ".jpg").isFile)
        assertFalse(File(images, expected.id + ".trash").exists())
        assertEquals(setOf(expected.id + ".jpg"), fileNames(images))

        database.writableDatabase.execSQL("DROP TRIGGER fail_delete")
        source.delete(expected.id)
        assertEquals(emptyList(), source.load(all))
        assertEquals(emptySet(), fileNames(images))
    }

    @Test
    fun unknownObservationHasNoThumbnailAndCanBeDeletedIdempotently() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val missingId = observation(42).id
        assertNull(source.thumbnail(missingId))
        assertEquals(Unit, source.delete(missingId))
        assertEquals(Unit, source.delete(missingId))
        assertEquals(emptyList(), source.load(all))
        assertEquals(emptySet(), fileNames(images))
    }

    @Test
    fun startupRemovesManagedPartsAndOrphanImagesButKeepsOwnedImagesAndUnmanagedFiles() = withDatabase { context, name, database, images ->
        val owned = observation(50)
        SqliteHistoryLocalSource(database, images).save(SaveObservationParams(owned, pixels(79)))
        val orphan = observation(51).id
        File(images, owned.id + ".part").writeBytes(pixels(13))
        File(images, orphan + ".part").writeBytes(pixels(19))
        File(images, orphan + ".jpg").writeBytes(pixels(23))
        val foreignJpeg = File(images, "unmanaged.jpg").apply { writeBytes(pixels(97)) }
        val foreignPart = File(images, "unmanaged.part").apply { writeBytes(pixels(101)) }
        val managedNameDirectory = File(images, observation(52).id + ".part").apply { assertTrue(mkdir()) }

        database.close()
        ObservationsDatabase(context, name).use { reopened ->
            val restored = SqliteHistoryLocalSource(reopened, images)
            assertEquals(listOf(owned), restored.load(all))
            assertContentEquals(pixels(79), restored.thumbnail(owned.id))
            assertNull(restored.thumbnail(orphan))
            assertFalse(File(images, owned.id + ".part").exists())
            assertFalse(File(images, orphan + ".part").exists())
            assertFalse(File(images, orphan + ".jpg").exists())
            assertContentEquals(pixels(97), foreignJpeg.readBytes())
            assertContentEquals(pixels(101), foreignPart.readBytes())
            assertTrue(managedNameDirectory.isDirectory)
        }
    }

    @Test
    fun startupRestoresStagedTrashWhenMetadataExistsAndRemovesTrashWithoutMetadata() = withDatabase { context, name, database, images ->
        val owned = observation(60, result = ObservationResult.DISEASE_CANDIDATE)
        SqliteHistoryLocalSource(database, images).save(SaveObservationParams(owned, pixels(107)))
        val image = File(images, owned.id + ".jpg")
        val trash = File(images, owned.id + ".trash")
        assertTrue(image.renameTo(trash))
        val orphanTrash = File(images, observation(61).id + ".trash").apply { writeBytes(pixels(109)) }
        assertFalse(image.exists())

        database.close()
        ObservationsDatabase(context, name).use { reopened ->
            val restored = SqliteHistoryLocalSource(reopened, images)
            // Thumbnail can be the first access: recovery must not depend on loading the list.
            assertContentEquals(pixels(107), restored.thumbnail(owned.id))
            assertEquals(listOf(owned), restored.load(all))
            assertTrue(image.isFile)
            assertFalse(trash.exists())
            assertFalse(orphanTrash.exists())
            assertEquals(setOf(owned.id + ".jpg"), fileNames(images))
        }
    }

    @Test
    fun startupDiscardsStaleTrashInsteadOfOverwritingAnAlreadyInstalledOwnedImage() = withDatabase { context, name, database, images ->
        val owned = observation(62)
        SqliteHistoryLocalSource(database, images).save(SaveObservationParams(owned, pixels(113)))
        val trash = File(images, owned.id + ".trash").apply { writeBytes(pixels(127)) }
        database.close()
        ObservationsDatabase(context, name).use { reopened ->
            val restored = SqliteHistoryLocalSource(reopened, images)
            assertContentEquals(pixels(113), restored.thumbnail(owned.id))
            assertEquals(listOf(owned), restored.load(all))
            assertFalse(trash.exists())
        }
    }

    @Test
    fun malformedAndTraversalIdsAreRejectedForSaveDeleteAndThumbnailWithoutChangingOutsideFiles() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val outsideImage = File(temporary.root, "outside.jpg").apply { writeBytes(pixels(131)) }
        val outsideTrash = File(temporary.root, "outside.trash").apply { writeBytes(pixels(137)) }
        val invalidIds = listOf("../outside", "..\\outside", File(temporary.root, "outside").absolutePath,
            observation(70).id + "/../../outside", observation(70).id + ".jpg", "not-a-uuid",
            "01020304-0506-4708-890a-00000000000g", "")
        invalidIds.forEach { id ->
            assertFailsWith<IllegalArgumentException> { source.save(SaveObservationParams(observation(70).copy(id = id), pixels(139))) }
            assertFailsWith<IllegalArgumentException> { source.delete(id) }
            assertFailsWith<IllegalArgumentException> { source.thumbnail(id) }
            assertContentEquals(pixels(131), outsideImage.readBytes())
            assertContentEquals(pixels(137), outsideTrash.readBytes())
        }
        assertEquals(emptyList(), source.load(all))
        assertEquals(emptySet(), fileNames(images))
    }

    @Test
    fun invalidQueryLimitsAreRejectedWithoutRemovingStoredRowsOrPhotos() = withDatabase { _, _, database, images ->
        val source = SqliteHistoryLocalSource(database, images)
        val expected = observation(80)
        source.save(SaveObservationParams(expected, pixels(149)))
        listOf(-1, 0, 201, Int.MAX_VALUE).forEach { limit ->
            assertFailsWith<IllegalArgumentException> { source.load(all.copy(limit = limit)) }
        }
        assertEquals(listOf(expected), source.load(all))
        assertContentEquals(pixels(149), source.thumbnail(expected.id))
        assertEquals(setOf(expected.id + ".jpg"), fileNames(images))
    }

    private fun observation(index: Int, time: Instant = capturedAt, result: ObservationResult = ObservationResult.HEALTHY,
        confidence: Float? = 0.875f) = Observation(
        id = "01020304-0506-4708-890a-" + index.toString(16).padStart(12, '0'),
        capturedAt = time,
        result = result,
        confidence = confidence,
        modelId = "classifier-fixture-$index",
        diseaseId = if (result == ObservationResult.DISEASE_CANDIDATE) "tomato.late-blight-$index" else null,
        diseaseName = if (result == ObservationResult.DISEASE_CANDIDATE) "Фитофтороз $index" else null,
    )

    // Deliberately distinct opaque byte fixtures. This storage boundary must preserve bytes,
    // not decode, re-encode, or otherwise alter the scanner's JPEG payload.
    private fun pixels(marker: Int) = byteArrayOf(-1, -40, marker.toByte(), 11, 37, -1, -39)
    private fun fileNames(directory: File) = directory.listFiles().orEmpty().map { it.name }.toSet()

    private fun withDatabase(block: suspend (Context, String, ObservationsDatabase, File) -> Unit) = runTest {
        // Match greenhouse/android-data: sqlite4java on Windows needs short paths rather
        // than Robolectric's sandbox path containing full test/package names.
        val context = ShortDatabaseContext(RuntimeEnvironment.getApplication(), temporary.root)
        val name = "qa.db"
        val database = ObservationsDatabase(context, name)
        val images = File(temporary.root, "images")
        try { block(context, name, database, images) }
        finally { database.close(); context.deleteDatabase(name) }
    }

    private class ShortDatabaseContext(base: Context, private val directory: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String): File = File(directory, name)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, SQLiteDatabase.CREATE_IF_NECESSARY)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
            SQLiteDatabase.openDatabase(getDatabasePath(name).absolutePath, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        override fun deleteDatabase(name: String): Boolean = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
    }
}
