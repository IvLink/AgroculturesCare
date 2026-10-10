package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.repository.HistoryRepository
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*

internal class DeleteObservationUseCaseTest {
    private val source = RecordingHistoryLocalSource()
    private val useCase = DeleteObservationUseCase(HistoryRepository(source), EmptyCoroutineContext, DefaultExceptionsResolver())

    @Test
    fun `when observation is deleted then exact stable ID is forwarded once`() = runTest {
        val id = observationFixture().id
        assertEquals(Unit, useCase.execute(id).getOrThrow())
        assertEquals(listOf(id), source.deletes)
    }

    @Test
    fun `when ID is blank then nothing is deleted`() = runTest {
        listOf("", " \t\n").forEach { assertInvalidHistoryInput(useCase.execute(it)) }
        assertEquals(emptyList(), source.deletes)
    }

    @Test
    fun `when deletion fails then mapped cause and message are preserved`() = runTest {
        val cause = IllegalStateException("fixture delete failed")
        source.failure = cause
        val failure = assertIs<BusinessException.WarningException>(useCase.execute(observationFixture().id).exceptionOrNull())
        assertRecoveredHistoryCause(cause, failure.cause)
        assertEquals("fixture delete failed", failure.message)
        assertEquals(listOf(observationFixture().id), source.deletes)
    }
}
