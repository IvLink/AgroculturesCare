package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.repository.HistoryRepository
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class LoadObservationThumbnailUseCaseTest {
    private val source = RecordingHistoryLocalSource()
    private val useCase = LoadObservationThumbnailUseCase(HistoryRepository(source), EmptyCoroutineContext, DefaultExceptionsResolver())

    @Test
    fun `when thumbnail exists then exact pixels are returned for the requested stable ID`() = runTest {
        val pixels = thumbnailFixture()
        source.thumbnailResult = pixels
        assertContentEquals(pixels, useCase.execute(observationFixture().id).getOrThrow())
        assertEquals(listOf(observationFixture().id), source.thumbnails)
    }

    @Test
    fun `when thumbnail is missing then null is returned without inventing image bytes`() = runTest {
        assertNull(useCase.execute(observationFixture().id).getOrThrow())
        assertEquals(listOf(observationFixture().id), source.thumbnails)
    }

    @Test
    fun `when ID is blank then thumbnail storage is not read`() = runTest {
        listOf("", " \t\n").forEach { assertInvalidHistoryInput(useCase.execute(it)) }
        assertEquals(emptyList(), source.thumbnails)
    }

    @Test
    fun `when thumbnail read fails then mapped cause and message are preserved`() = runTest {
        val cause = IllegalStateException("fixture thumbnail read failed")
        source.failure = cause
        val failure = assertIs<BusinessException.WarningException>(useCase.execute(observationFixture().id).exceptionOrNull())
        assertRecoveredHistoryCause(cause, failure.cause)
        assertEquals("fixture thumbnail read failed", failure.message)
        assertEquals(listOf(observationFixture().id), source.thumbnails)
    }
}
