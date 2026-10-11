package link.agroculturescare.scan

import androidx.camera.core.ImageProxy
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.scan.domain.LeafDetectionResult
import link.agroculturescare.scan.domain.LeafImage
import link.agroculturescare.scan.flow.ScanUIEvent
import kotlin.test.*

/** No pixels, Bitmap, model or storage are needed to execute the analyzer's detection failure paths. */
internal class AgroImageAnalyzerTest {
    @Test
    fun `when detector returns cancellation then it propagates without failure event and closes frame`() {
        verifyPropagation(CancellationException("returned cancellation"), FailurePoint.RESULT)
    }

    @Test
    fun `when detector throws cancellation then it propagates without failure event and closes frame`() {
        verifyPropagation(CancellationException("thrown cancellation"), FailurePoint.EXECUTE)
    }

    @Test
    fun `when detector getter is cancelled then it propagates without execution and closes frame`() {
        verifyPropagation(CancellationException("getter cancellation"), FailurePoint.GETTER)
    }

    @Test
    fun `when detector returns fatal error then it propagates without failure event and closes frame`() {
        verifyPropagation(AssertionError("returned fatal"), FailurePoint.RESULT)
    }

    @Test
    fun `when detector throws fatal error then it propagates without failure event and closes frame`() {
        verifyPropagation(Error("thrown fatal"), FailurePoint.EXECUTE)
    }

    @Test
    fun `when detector getter throws fatal error then it propagates without execution and closes frame`() {
        verifyPropagation(AssertionError("getter fatal"), FailurePoint.GETTER)
    }

    @Test
    fun `when detector returns ordinary failure then exactly one failure event is emitted and capture can retry`() {
        val failure = IllegalArgumentException("recoverable detector failure")
        val fixture = Fixture(failure, FailurePoint.RESULT)
        try {
            assertTrue(fixture.analyzer.requestCapture(0.75f))
            fixture.analyzer.analyze(fixture.frame)
            assertEquals(1, fixture.events.size)
            assertSame(failure, assertIs<ScanUIEvent.OnAnalysisFailed>(fixture.events.single()).error)
            assertEquals(1, fixture.detectorCalls)
            assertEquals(0, fixture.saverResolutions)
            assertEquals(1, fixture.frameCloseCalls)
            assertTrue(fixture.analyzer.requestCapture(0.75f))
        } finally { fixture.analyzer.close() }
        assertEquals(1, fixture.detectorCloseCalls)
    }

    private fun verifyPropagation(failure: Throwable, point: FailurePoint) {
        val fixture = Fixture(failure, point)
        try {
            assertTrue(fixture.analyzer.requestCapture(0.75f))
            val actual = when (failure) {
                is CancellationException -> assertFailsWith<CancellationException> { fixture.analyzer.analyze(fixture.frame) }
                is Error -> assertFailsWith<Error> { fixture.analyzer.analyze(fixture.frame) }
                else -> error("Expected cancellation or fatal fixture")
            }
            assertEquals(failure::class, actual::class)
            assertEquals(failure.message, actual.message)
            assertSame(failure, actual.cause ?: actual)
            assertEquals(emptyList(), fixture.events, "Do not turn cancellation/fatal errors into UI failure events")
            assertEquals(if (point == FailurePoint.GETTER) 0 else 1, fixture.detectorCalls)
            assertEquals(0, fixture.saverResolutions)
            assertEquals(1, fixture.frameCloseCalls, "ImageProxy.use must close even when failure escapes")
            assertTrue(fixture.analyzer.requestCapture(0.75f), "finally must release capture claim")
        } finally { fixture.analyzer.close() }
        assertEquals(1, fixture.detectorCloseCalls, "finally must end active analysis so detector can close")
        fixture.analyzer.close()
        assertEquals(1, fixture.detectorCloseCalls)
        assertFalse(fixture.analyzer.requestCapture(0.75f))
    }

    private enum class FailurePoint { GETTER, EXECUTE, RESULT }

    private class Fixture(private val failure: Throwable, private val point: FailurePoint) {
        val events = mutableListOf<ScanUIEvent>()
        var frameCloseCalls = 0
        var detectorCalls = 0
        var detectorCloseCalls = 0
        var saverResolutions = 0
        val frame = Proxy.newProxyInstance(ImageProxy::class.java.classLoader, arrayOf(ImageProxy::class.java)) { proxy, method, args ->
            when (method.name) {
                "close" -> { frameCloseCalls++; null }
                "toString" -> "QA frame without pixels"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw AssertionError("Failure path must not access frame pixels: ${method.name}")
            }
        } as ImageProxy
        private val detector = object : UseCase<LeafImage, LeafDetectionResult> {
            override suspend fun execute(param: LeafImage): Result<LeafDetectionResult> {
                detectorCalls++
                assertEquals(0, frameCloseCalls)
                if (point == FailurePoint.EXECUTE) throw failure
                return Result.failure(failure)
            }
        }
        val analyzer = AgroImageAnalyzer(
            detectLeafDisease = { if (point == FailurePoint.GETTER) throw failure else detector },
            onUIEvent = events::add,
            closeDetector = { detectorCloseCalls++ },
            recordObservation = { saverResolutions++; error("Failed detection must not resolve storage") },
        )
    }
}
