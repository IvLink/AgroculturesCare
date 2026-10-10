package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.repository.HistoryRepository
import link.agroculturescare.history.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class SaveObservationUseCaseTest {
    private val source = RecordingHistoryLocalSource()
    private val useCase = SaveObservationUseCase(HistoryRepository(source), EmptyCoroutineContext, DefaultExceptionsResolver())
    private val observation = observationFixture()

    @Test
    fun `when valid capture is saved then exact metadata and copied pixels reach storage and stored result is returned`() = runTest {
        val pixels = thumbnailFixture()
        val expectedPixels = pixels.copyOf()
        val stored = observation.copy(modelId = "original-stable-id-model", confidence = 0.625f)
        source.saveResult = stored

        assertEquals(stored, useCase.execute(SaveObservationParams(observation, pixels)).getOrThrow())
        val request = source.saves.single()
        assertEquals(observation, request.observation)
        assertContentEquals(expectedPixels, request.thumbnailJpeg)
        assertNotSame(pixels, request.thumbnailJpeg)
        pixels[2] = 99
        assertContentEquals(expectedPixels, request.thumbnailJpeg)
    }

    @Test
    fun `when capture ID is malformed or path shaped then storage is never called`() = runTest {
        val invalidIds = listOf("", " ", "../photo", "..\\photo", "13572468-bdf0-4ace-8fed-0123456789ag",
            "13572468-bdf0-4ace-8fed-0123456789a", observation.id + ".jpg", "x" + observation.id)
        invalidIds.forEach { id ->
            assertInvalidHistoryInput(useCase.execute(SaveObservationParams(observation.copy(id = id), thumbnailFixture())))
        }
        assertEquals(emptyList(), source.saves)
    }

    @Test
    fun `when UUID has uppercase hex then original stable ID is forwarded without rewriting`() = runTest {
        val uppercase = observation.copy(id = observation.id.uppercase())
        assertEquals(uppercase, useCase.execute(SaveObservationParams(uppercase, thumbnailFixture())).getOrThrow())
        assertEquals(uppercase, source.saves.single().observation)
    }

    @Test
    fun `when model ID is empty or whitespace then storage is never called`() = runTest {
        listOf("", " \t\n").forEach { model ->
            assertInvalidHistoryInput(useCase.execute(SaveObservationParams(observation.copy(modelId = model), thumbnailFixture())))
        }
        assertEquals(emptyList(), source.saves)
    }

    @Test
    fun `when confidence is null zero or one then value is preserved exactly`() = runTest {
        listOf(null, 0f, 1f).forEach { confidence ->
            val input = observation.copy(confidence = confidence)
            assertEquals(input, useCase.execute(SaveObservationParams(input, thumbnailFixture())).getOrThrow())
        }
        assertEquals(listOf(null, 0f, 1f), source.saves.map { it.observation.confidence })
    }

    @Test
    fun `when confidence is out of range or nonfinite then storage is never called`() = runTest {
        listOf(-0.001f, 1.001f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).forEach { confidence ->
            assertInvalidHistoryInput(useCase.execute(SaveObservationParams(observation.copy(confidence = confidence), thumbnailFixture())))
        }
        assertEquals(emptyList(), source.saves)
    }

    @Test
    fun `when thumbnail is empty or exceeds one MiB then storage is never called`() = runTest {
        listOf(byteArrayOf(), ByteArray(1_048_577) { 42 }).forEach { bytes ->
            assertInvalidHistoryInput(useCase.execute(SaveObservationParams(observation, bytes)))
        }
        assertEquals(emptyList(), source.saves)
    }

    @Test
    fun `when thumbnail is exactly one MiB then all bytes are saved`() = runTest {
        val bytes = ByteArray(1_048_576) { (it % 251).toByte() }
        assertEquals(observation, useCase.execute(SaveObservationParams(observation, bytes)).getOrThrow())
        assertContentEquals(bytes, source.saves.single().thumbnailJpeg)
    }

    @Test
    fun `when candidate lacks either disease field then storage is never called`() = runTest {
        listOf(null, "", " \t").forEach { missing ->
            assertInvalidHistoryInput(useCase.execute(SaveObservationParams(observation.copy(diseaseId = missing), thumbnailFixture())))
            assertInvalidHistoryInput(useCase.execute(SaveObservationParams(observation.copy(diseaseName = missing), thumbnailFixture())))
        }
        assertEquals(emptyList(), source.saves)
    }

    @Test
    fun `when result is not a candidate then disease fields must both be absent`() = runTest {
        val otherResults = listOf(ObservationResult.HEALTHY, ObservationResult.UNCERTAIN, ObservationResult.INPUT_REJECTED)
        otherResults.forEach { result ->
            val clean = observation.copy(result = result, diseaseId = null, diseaseName = null)
            assertEquals(clean, useCase.execute(SaveObservationParams(clean, thumbnailFixture())).getOrThrow())
            listOf("", "not-a-disease").forEach { forbidden ->
                assertInvalidHistoryInput(useCase.execute(SaveObservationParams(clean.copy(diseaseId = forbidden), thumbnailFixture())))
                assertInvalidHistoryInput(useCase.execute(SaveObservationParams(clean.copy(diseaseName = forbidden), thumbnailFixture())))
            }
        }
        assertEquals(otherResults.map { observation.copy(result = it, diseaseId = null, diseaseName = null) }, source.saves.map { it.observation })
    }

    @Test
    fun `when storage fails then mapped failure preserves the cause and no retry is invented`() = runTest {
        val cause = IllegalStateException("fixture thumbnail install failed")
        source.failure = cause
        val failure = assertIs<BusinessException.WarningException>(useCase.execute(SaveObservationParams(observation, thumbnailFixture())).exceptionOrNull())
        assertRecoveredHistoryCause(cause, failure.cause)
        assertEquals("fixture thumbnail install failed", failure.message)
        assertEquals(observation, source.saves.single().observation)
    }
}
