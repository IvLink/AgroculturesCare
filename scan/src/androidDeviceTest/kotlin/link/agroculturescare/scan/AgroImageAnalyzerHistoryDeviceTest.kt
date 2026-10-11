package link.agroculturescare.scan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.history.model.Observation
import link.agroculturescare.history.model.ObservationResult
import link.agroculturescare.history.model.ObservationWindowQuery
import link.agroculturescare.history.model.SaveObservationParams
import link.agroculturescare.scan.domain.DetectedDisease
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.flow.ScanEffect
import link.agroculturescare.scan.flow.ScanStatus
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.flow.ScanViewModel
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant

/** Synthetic RGBA frame -> production analyzer/crop/cache/encoder -> real use case -> disk SQLite/JPEG.
 * The detector is the only fake business dependency. No ONNX, camera hardware, or Gemma runs.
 */
@RunWith(AndroidJUnit4::class)
class AgroImageAnalyzerHistoryDeviceTest {
    @Test
    fun candidateAutomaticallyPersistsBeforeRecommendationsAndConfirmationDoesNotSaveItAgain() = withStorage { storage ->
        val disease = DetectedDisease("Доменный фитофтороз", 0.9375f, "late_blight")
        verifyPersistedCapture(storage, LeafDetectionResult.Disease(disease), ObservationResult.DISEASE_CANDIDATE,
            confidence = 0.9375f, cropSize = 224, status = ScanStatus.Candidate, disease = disease)
    }

    @Test
    fun healthyAutomaticallyPersistsItsRealConfidenceAndClassifierCropWithoutRecommendations() = withStorage { storage ->
        verifyPersistedCapture(storage, LeafDetectionResult.Healthy(0.96875f), ObservationResult.HEALTHY,
            confidence = 0.96875f, cropSize = 224, status = ScanStatus.Healthy)
    }

    @Test
    fun uncertainAutomaticallyPersistsItsRealConfidenceAndClassifierCropWithoutRecommendations() = withStorage { storage ->
        verifyPersistedCapture(storage, LeafDetectionResult.Uncertain(0.6875f), ObservationResult.UNCERTAIN,
            confidence = 0.6875f, cropSize = 224, status = ScanStatus.Uncertain)
    }

    @Test
    fun rejectedInputAutomaticallyPersistsComplementScoreAndOnlyTheGateCrop() = withStorage { storage ->
        verifyPersistedCapture(storage, LeafDetectionResult.InputRejected(0.125f), ObservationResult.INPUT_REJECTED,
            confidence = 0.875f, cropSize = 160, status = ScanStatus.InputRejected)
    }

    @Test
    fun unavailableModelClosesClaimedFrameWithoutResolvingSaverOrCreatingHistory() = withStorage { storage ->
        val fixture = Fixture(storage, Result.success(LeafDetectionResult.ModelUnavailable), cropSize = 160)
        try {
            fixture.capture()
            assertEquals(listOf<ScanUIEvent>(ScanUIEvent.OnFrameAnalyzed(LeafDetectionResult.ModelUnavailable)), fixture.events)
            assertEquals(ScanStatus.ModelUnavailable, fixture.vm.viewState.value.status)
            assertEquals(1, fixture.detectorCalls)
            assertEquals(0, fixture.saverResolutions)
            assertEquals(emptyList(), fixture.saveRequests)
            assertEquals(emptyList(), storage.source.load(all))
            assertEquals(emptySet(), imageNames(storage))
            assertEquals(1, fixture.frame.closeCalls)
            assertTrue(fixture.analyzer.requestCapture(0.75f), "Claim must finish even without an observation")
        } finally { fixture.analyzer.close() }
    }

    @Test
    fun failedDetectionClosesClaimedFrameAndEmitsOnlyAnalysisFailureWithoutSaving() = withStorage { storage ->
        val cause = IllegalStateException("synthetic detector failure")
        val fixture = Fixture(storage, Result.failure(cause), cropSize = 224)
        try {
            fixture.capture()
            assertEquals(1, fixture.events.size)
            assertSame(cause, assertIs<ScanUIEvent.OnAnalysisFailed>(fixture.events.single()).error)
            assertEquals(ScanStatus.Idle, fixture.vm.viewState.value.status)
            assertEquals("synthetic detector failure", fixture.vm.viewState.value.errorMessage)
            assertEquals(0, fixture.saverResolutions)
            assertEquals(emptyList(), fixture.saveRequests)
            assertEquals(emptyList(), storage.source.load(all))
            assertEquals(emptySet(), imageNames(storage))
            assertEquals(1, fixture.frame.closeCalls)
            assertTrue(fixture.analyzer.requestCapture(0.75f), "Failure must release the claimed capture")
        } finally { fixture.analyzer.close() }
    }

    @Test
    fun unarmedAndCancelledFramesAreClosedWithoutReadingPixelsRunningDetectorOrSaving() = withStorage { storage ->
        val fixture = Fixture(storage, Result.success(LeafDetectionResult.Healthy(0.9375f)), cropSize = 224)
        try {
            val unarmed = RgbaImageProxyFixture()
            fixture.analyzer.analyze(unarmed)
            assertEquals(1, unarmed.closeCalls)
            assertEquals(0, unarmed.bufferReads)
            assertTrue(fixture.analyzer.requestCapture(0.75f))
            fixture.analyzer.cancelCapture()
            fixture.analyzer.analyze(fixture.frame)
            assertEquals(1, fixture.frame.closeCalls)
            assertEquals(0, fixture.frame.bufferReads)
            assertEquals(0, fixture.detectorCalls)
            assertEquals(0, fixture.saverResolutions)
            assertEquals(emptyList(), fixture.events)
            assertEquals(emptyList(), fixture.saveRequests)
            assertEquals(emptyList(), storage.source.load(all))
            assertEquals(emptySet(), imageNames(storage))
        } finally { fixture.analyzer.close() }
    }

    @Test
    fun realStorageFailureEmitsSeparateHistoryFailureAndKeepsCandidateAvailableForRecommendations() = withStorage { storage ->
        storage.source.load(all) // Initialize the real schema before installing a test-only failure trigger.
        storage.database.writableDatabase.execSQL("""CREATE TRIGGER fail_insert BEFORE INSERT ON observations
            BEGIN SELECT RAISE(ABORT, 'synthetic history insert veto'); END""")
        val disease = DetectedDisease("Мозаика из детектора", 0.96875f, "mosaic_virus")
        val result = LeafDetectionResult.Disease(disease)
        val fixture = Fixture(storage, Result.success(result), cropSize = 224)
        try {
            fixture.capture()
            assertEquals(listOf(ScanUIEvent.OnFrameAnalyzed(result), ScanUIEvent.OnObservationSaveFailed), fixture.events)
            assertEquals(ScanStatus.Candidate, fixture.vm.viewState.value.status)
            assertEquals(disease, fixture.vm.viewState.value.candidate)
            assertTrue(fixture.vm.viewState.value.historySaveFailed)
            assertNull(fixture.vm.viewState.value.savedObservationId)
            assertNull(fixture.vm.viewState.value.errorMessage)
            assertEquals(1, fixture.saverResolutions)
            assertEquals(1, fixture.saveRequests.size)
            assertEquals(emptyList(), storage.source.load(all))
            assertEquals(emptySet(), imageNames(storage), "Failed insert must leave neither JPEG nor part/trash files")
            assertEquals(1, fixture.frame.closeCalls)
            fixture.vm.onUIEvent(ScanUIEvent.OnConfirmCandidate)
            assertEquals(ScanEffect.DiagnoseDisease(disease.name), fixture.vm.effects.first())
            assertEquals(1, fixture.saveRequests.size)
            assertTrue(fixture.analyzer.requestCapture(0.75f), "Storage failure must release the claimed frame")
        } finally { fixture.analyzer.close() }
    }

    @Test
    fun cancelledDetectionResultEscapesWithoutFailureEventAndReleasesFrame() = withStorage { storage ->
        verifyDetectionPropagation(storage, CancellationException("detector result cancelled"), FailurePoint.RESULT)
    }

    @Test
    fun thrownDetectionCancellationEscapesWithoutFailureEventAndReleasesFrame() = withStorage { storage ->
        verifyDetectionPropagation(storage, CancellationException("detector execution cancelled"), FailurePoint.EXECUTE)
    }

    @Test
    fun cancelledDetectorResolutionEscapesWithoutFailureEventAndReleasesFrame() = withStorage { storage ->
        verifyDetectionPropagation(storage, CancellationException("detector getter cancelled"), FailurePoint.GETTER)
    }

    @Test
    fun fatalDetectionResultEscapesWithoutFailureEventAndReleasesFrame() = withStorage { storage ->
        verifyDetectionPropagation(storage, AssertionError("detector result fatal"), FailurePoint.RESULT)
    }

    @Test
    fun thrownFatalDetectionEscapesWithoutFailureEventAndReleasesFrame() = withStorage { storage ->
        verifyDetectionPropagation(storage, Error("detector execution fatal"), FailurePoint.EXECUTE)
    }

    @Test
    fun fatalDetectorResolutionEscapesWithoutFailureEventAndReleasesFrame() = withStorage { storage ->
        verifyDetectionPropagation(storage, AssertionError("detector getter fatal"), FailurePoint.GETTER)
    }

    @Test
    fun cancelledSaveResultEscapesWithoutHistoryFailureAndKeepsAnalyzedCandidate() = withStorage { storage ->
        verifySavePropagation(storage, CancellationException("save result cancelled"), FailurePoint.RESULT)
    }

    @Test
    fun thrownSaveCancellationEscapesWithoutHistoryFailureAndKeepsAnalyzedCandidate() = withStorage { storage ->
        verifySavePropagation(storage, CancellationException("save execution cancelled"), FailurePoint.EXECUTE)
    }

    @Test
    fun cancelledSaverResolutionEscapesWithoutHistoryFailureAndKeepsAnalyzedCandidate() = withStorage { storage ->
        verifySavePropagation(storage, CancellationException("save getter cancelled"), FailurePoint.GETTER)
    }

    @Test
    fun fatalSaveResultEscapesWithoutHistoryFailureAndKeepsAnalyzedCandidate() = withStorage { storage ->
        verifySavePropagation(storage, AssertionError("save result fatal"), FailurePoint.RESULT)
    }

    @Test
    fun thrownFatalSaveEscapesWithoutHistoryFailureAndKeepsAnalyzedCandidate() = withStorage { storage ->
        verifySavePropagation(storage, Error("save execution fatal"), FailurePoint.EXECUTE)
    }

    @Test
    fun fatalSaverResolutionEscapesWithoutHistoryFailureAndKeepsAnalyzedCandidate() = withStorage { storage ->
        verifySavePropagation(storage, AssertionError("save getter fatal"), FailurePoint.GETTER)
    }

    private suspend fun verifyDetectionPropagation(storage: AnalyzerHistoryTestStorage, failure: Throwable, point: FailurePoint) {
        val detection = if (point == FailurePoint.RESULT) Result.failure(failure)
            else Result.success(LeafDetectionResult.Healthy(0.9375f))
        val fixture = Fixture(storage, detection, cropSize = 224)
        when (point) {
            FailurePoint.GETTER -> fixture.detectorResolutionFailure = failure
            FailurePoint.EXECUTE -> fixture.detectorExecuteFailure = failure
            FailurePoint.RESULT -> Unit
        }
        try {
            assertPropagation(failure) { fixture.capture() }
            assertEquals(emptyList(), fixture.events, "Cancellation/fatal errors are not analysis failure UI events")
            assertEquals(ScanStatus.Capturing, fixture.vm.viewState.value.status)
            assertNull(fixture.vm.viewState.value.errorMessage)
            assertEquals(if (point == FailurePoint.GETTER) 0 else 1, fixture.detectorCalls)
            assertEquals(0, fixture.saverResolutions)
            assertEquals(emptyList(), fixture.saveRequests)
            assertEquals(emptyList(), storage.source.load(all))
            assertEquals(emptySet(), imageNames(storage))
            assertEquals(1, fixture.frame.closeCalls)
            assertTrue(fixture.analyzer.requestCapture(0.75f), "finally must release the capture claim")
            fixture.analyzer.close()
            assertEquals(1, fixture.detectorCloseCalls, "finally must end active analysis so close can release detector")
            assertFalse(fixture.analyzer.requestCapture(0.75f))
        } finally { fixture.analyzer.close() }
    }

    private suspend fun verifySavePropagation(storage: AnalyzerHistoryTestStorage, failure: Throwable, point: FailurePoint) {
        val disease = DetectedDisease("Retained scan candidate", 0.9375f, "candidate-id")
        val result = LeafDetectionResult.Disease(disease)
        val fixture = Fixture(storage, Result.success(result), cropSize = 224)
        when (point) {
            FailurePoint.GETTER -> fixture.saverResolutionFailure = failure
            FailurePoint.EXECUTE -> fixture.saverExecuteFailure = failure
            FailurePoint.RESULT -> fixture.saverResultFailure = failure
        }
        try {
            assertPropagation(failure) { fixture.capture() }
            assertEquals(listOf<ScanUIEvent>(ScanUIEvent.OnFrameAnalyzed(result)), fixture.events,
                "Do not emit either OnAnalysisFailed or OnObservationSaveFailed for cancellation/fatal errors")
            assertEquals(ScanStatus.Candidate, fixture.vm.viewState.value.status)
            assertEquals(disease, fixture.vm.viewState.value.candidate)
            assertFalse(fixture.vm.viewState.value.historySaveFailed)
            assertNull(fixture.vm.viewState.value.savedObservationId)
            assertNull(fixture.vm.viewState.value.errorMessage)
            assertEquals(1, fixture.saverResolutions)
            assertEquals(if (point == FailurePoint.GETTER) 0 else 1, fixture.saveRequests.size)
            assertEquals(emptyList(), storage.source.load(all))
            assertEquals(emptySet(), imageNames(storage))
            assertEquals(1, fixture.frame.closeCalls)
            assertTrue(fixture.analyzer.requestCapture(0.75f), "finally must release the claimed frame")
            fixture.analyzer.close()
            assertEquals(1, fixture.detectorCloseCalls)
        } finally { fixture.analyzer.close() }
    }

    private fun assertPropagation(expected: Throwable, block: () -> Unit) {
        val actual = when (expected) {
            is CancellationException -> assertFailsWith<CancellationException>(block = block)
            is Error -> assertFailsWith<Error>(block = block)
            else -> error("Fixture requires cancellation or fatal error")
        }
        assertEquals(expected::class, actual::class)
        assertEquals(expected.message, actual.message)
        assertSame(expected, actual.cause ?: actual) // runBlocking stack-trace recovery may copy the throwable.
    }

    private enum class FailurePoint { GETTER, EXECUTE, RESULT }

    private suspend fun verifyPersistedCapture(storage: AnalyzerHistoryTestStorage, result: LeafDetectionResult,
        kind: ObservationResult, confidence: Float, cropSize: Int, status: ScanStatus, disease: DetectedDisease? = null) {
        val fixture = Fixture(storage, Result.success(result), cropSize)
        try {
            val before = Clock.System.now()
            fixture.capture()
            val after = Clock.System.now()
            val request = fixture.saveRequests.single()
            val submitted = request.observation
            val uuid = UUID.fromString(submitted.id)
            assertEquals(uuid.toString(), submitted.id)
            assertEquals(4, uuid.version())
            assertEquals(2, uuid.variant())
            assertTrue(submitted.capturedAt >= before && submitted.capturedAt <= after, "Capture date must be created for this frame")
            assertEquals(Observation(submitted.id, submitted.capturedAt, kind, confidence, modelId,
                disease?.classId, disease?.name), submitted)
            assertEquals(listOf(ScanUIEvent.OnFrameAnalyzed(result), ScanUIEvent.OnObservationSaved(submitted.id)), fixture.events)
            assertEquals(status, fixture.vm.viewState.value.status, "Auto-saving must not require or trigger recommendations")
            assertEquals(submitted.id, fixture.vm.viewState.value.savedObservationId)
            assertFalse(fixture.vm.viewState.value.historySaveFailed)
            assertEquals(1, fixture.detectorCalls)
            assertEquals(1, fixture.saverResolutions)
            assertEquals(1, fixture.frame.closeCalls)
            assertEquals(fixture.readsAtDetectorExit, fixture.frame.bufferReads, "Saving must not reread the changed frame")
            assertEquals(if (cropSize == 160) listOf(160) else listOf(160, 224), fixture.consumedSizes)
            assertNotNull(fixture.unarmedDuringSave).also {
                assertEquals(1, it.closeCalls)
                assertEquals(0, it.bufferReads)
            }

            val persisted = submitted.copy(capturedAt = Instant.fromEpochMilliseconds(submitted.capturedAt.toEpochMilliseconds()))
            assertEquals(listOf(persisted), storage.source.load(all))
            val bytes = assertNotNull(storage.source.thumbnail(submitted.id))
            assertContentEquals(request.thumbnailJpeg, bytes)
            assertContentEquals(referenceJpeg(assertNotNull(fixture.consumedPixels), cropSize), bytes,
                "Stored JPEG must come from the exact array consumed by the detector")
            assertContentEquals(bytes, File(storage.images, submitted.id + ".jpg").readBytes())
            assertEquals(setOf(submitted.id + ".jpg"), imageNames(storage))
            assertThumbnail(bytes, cropSize)

            // A later unarmed callback must close its proxy without duplicating inference or storage.
            val next = RgbaImageProxyFixture()
            fixture.analyzer.analyze(next)
            assertEquals(1, next.closeCalls)
            assertEquals(0, next.bufferReads)
            assertEquals(1, fixture.detectorCalls)
            assertEquals(1, fixture.saveRequests.size)
            assertEquals(listOf(persisted), storage.source.load(all))
            if (disease != null) {
                fixture.vm.onUIEvent(ScanUIEvent.OnConfirmCandidate)
                assertEquals(ScanEffect.DiagnoseDisease(disease.name), fixture.vm.effects.first())
                assertEquals(1, fixture.saveRequests.size, "Recommendations must not save a second observation")
            }
            fixture.analyzer.close()
            storage.reopen()
            assertEquals(listOf(persisted), storage.source.load(all))
            assertContentEquals(bytes, storage.source.thumbnail(submitted.id))
        } finally { fixture.analyzer.close() }
    }

    private class Fixture(private val storage: AnalyzerHistoryTestStorage, private val detection: Result<LeafDetectionResult>,
        private val cropSize: Int) {
        val frame = RgbaImageProxyFixture()
        val vm = ScanViewModel()
        val events = mutableListOf<ScanUIEvent>()
        val saveRequests = mutableListOf<SaveObservationParams>()
        val consumedSizes = mutableListOf<Int>()
        var consumedPixels: IntArray? = null
        var readsAtDetectorExit = 0
        var detectorCalls = 0
        var saverResolutions = 0
        var detectorCloseCalls = 0
        var detectorResolutionFailure: Throwable? = null
        var detectorExecuteFailure: Throwable? = null
        var saverResolutionFailure: Throwable? = null
        var saverExecuteFailure: Throwable? = null
        var saverResultFailure: Throwable? = null
        var unarmedDuringSave: RgbaImageProxyFixture? = null
        private val detector = object : UseCase<LeafImage, LeafDetectionResult> {
            override suspend fun execute(param: LeafImage): Result<LeafDetectionResult> {
                detectorCalls++
                assertEquals(0, frame.closeCalls)
                consume(param, 160)
                if (cropSize == 224) consume(param, 224)
                readsAtDetectorExit = frame.bufferReads
                frame.replacePixelsAfterInference()
                detectorExecuteFailure?.let { throw it }
                return detection
            }
        }
        private val saver = object : UseCase<SaveObservationParams, Observation> {
            override suspend fun execute(param: SaveObservationParams): Result<Observation> {
                assertEquals(0, frame.closeCalls, "Frame must remain alive until the real save completes")
                assertEquals(listOf<ScanUIEvent>(ScanUIEvent.OnFrameAnalyzed(detection.getOrThrow())), events)
                assertFalse(analyzer.requestCapture(0.75f), "Claim cannot finish before metadata and image are stored")
                saveRequests += param
                saverExecuteFailure?.let { throw it }
                saverResultFailure?.let { return Result.failure(it) }
                val ignored = RgbaImageProxyFixture().also { unarmedDuringSave = it }
                analyzer.analyze(ignored) // Another callback while the original frame is still processing.
                assertEquals(1, ignored.closeCalls)
                assertEquals(0, ignored.bufferReads)
                assertEquals(1, detectorCalls)
                return storage.save.execute(param) // Real UseCase -> repository -> SQLite/files.
            }
        }
        val analyzer: AgroImageAnalyzer by lazy { AgroImageAnalyzer(
            detectLeafDisease = { detectorResolutionFailure?.let { throw it }; detector },
            closeDetector = { detectorCloseCalls++ },
            onUIEvent = { event ->
                events += event
                vm.onUIEvent(event)
                if (event is ScanUIEvent.OnObservationSaved) {
                    assertEquals(0, frame.closeCalls)
                    assertFalse(analyzer.requestCapture(0.75f))
                    runBlocking {
                        assertEquals(event.id, storage.source.load(all).single().id)
                        assertNotNull(storage.source.thumbnail(event.id))
                    }
                }
            },
            recordObservation = { saverResolutions++; saverResolutionFailure?.let { throw it }; saver },
            modelId = { modelId },
        ) }

        fun capture() {
            vm.onCaptureRequested { analyzer.requestCapture(0.75f) }
            assertEquals(ScanStatus.Capturing, vm.viewState.value.status)
            analyzer.analyze(frame)
        }

        private fun consume(image: LeafImage, size: Int) {
            val pixels = image.centerCropArgb(size)
            consumedSizes += size
            assertSame(pixels, image.centerCropArgb(size))
            assertEquals(size * size, pixels.size)
            assertEquals(Color.GREEN, pixels[(size / 4) * size + size / 4])
            assertEquals(Color.BLUE, pixels[(size * 3 / 4) * size + size * 3 / 4])
            consumedPixels = pixels
        }
    }

    private fun withStorage(block: suspend (AnalyzerHistoryTestStorage) -> Unit) = runBlocking {
        AnalyzerHistoryTestStorage(InstrumentationRegistry.getInstrumentation().targetContext).use { block(it) }
    }

    private fun referenceJpeg(pixels: IntArray, size: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
            return ByteArrayOutputStream().use { stream ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream))
                stream.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    private fun assertThumbnail(bytes: ByteArray, size: Int) {
        assertEquals(255, bytes[0].toInt() and 255)
        assertEquals(216, bytes[1].toInt() and 255)
        val bitmap = assertNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            assertEquals(size, bitmap.width)
            assertEquals(size, bitmap.height)
            val green = bitmap.getPixel(size / 4, size / 4)
            val blue = bitmap.getPixel(size * 3 / 4, size * 3 / 4)
            assertTrue(Color.green(green) > 240 && Color.red(green) < 15 && Color.blue(green) < 15)
            assertTrue(Color.blue(blue) > 240 && Color.red(blue) < 15 && Color.green(blue) < 15)
        } finally { bitmap.recycle() }
    }

    private fun imageNames(storage: AnalyzerHistoryTestStorage) = storage.images.listFiles().orEmpty().map { it.name }.toSet()

    private companion object {
        val all = ObservationWindowQuery(null, null, null, 200)
        val modelId = "gate-fixture.onnx:sha256:${"a".repeat(64)}|classifier-fixture.onnx:sha256:${"b".repeat(64)}"
    }
}
