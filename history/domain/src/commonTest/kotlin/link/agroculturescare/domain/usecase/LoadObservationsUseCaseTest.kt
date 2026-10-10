package link.agroculturescare.domain.usecase

import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.data.repository.HistoryRepository
import link.agroculturescare.domain.HistoryClockProvider
import link.agroculturescare.domain.HistoryTimeZoneProvider
import link.agroculturescare.history.model.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.*
import kotlin.time.Instant

internal class LoadObservationsUseCaseTest {
    private val source = RecordingHistoryLocalSource()
    private var now = Instant.parse("2026-10-09T23:30:00Z")
    private var zone: TimeZone = TimeZone.UTC
    private val useCase = LoadObservationsUseCase(HistoryRepository(source), HistoryClockProvider { now },
        HistoryTimeZoneProvider { zone }, EmptyCoroutineContext, DefaultExceptionsResolver())

    @Test
    fun `when all observations are requested then bounds stay null and exact result filter limit and rows are preserved`() = runTest {
        source.loadResult = listOf(observationFixture().copy(modelId = "returned-model-a"),
            observationFixture().copy(id = "24681357-ace0-4bdf-9abc-fedcba987654", modelId = "returned-model-b"))
        assertEquals(source.loadResult, useCase.execute(ObservationQuery(result = ObservationResult.UNCERTAIN, limit = 1)).getOrThrow())
        assertEquals(listOf(ObservationWindowQuery(null, null, ObservationResult.UNCERTAIN, 1)), source.loads)
    }

    @Test
    fun `when default query is used then all dates and all results with limit two hundred are requested`() = runTest {
        assertEquals(emptyList(), useCase.execute(ObservationQuery()).getOrThrow())
        assertEquals(listOf(ObservationWindowQuery(null, null, null, 200)), source.loads)
    }

    @Test
    fun `when today is requested near UTC midnight then local calendar date controls both bounds`() = runTest {
        zone = TimeZone.of("Asia/Tokyo")
        useCase.execute(ObservationQuery(ObservationPeriod.TODAY, ObservationResult.HEALTHY, 37)).getOrThrow()
        assertEquals(listOf(window("2026-10-09T15:00:00Z", "2026-10-10T15:00:00Z", ObservationResult.HEALTHY, 37)), source.loads)
    }

    @Test
    fun `when last seven days are requested then today and exactly six prior local dates are included`() = runTest {
        zone = TimeZone.of("Asia/Tokyo")
        useCase.execute(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS, ObservationResult.INPUT_REJECTED, 200)).getOrThrow()
        assertEquals(listOf(window("2026-10-03T15:00:00Z", "2026-10-10T15:00:00Z", ObservationResult.INPUT_REJECTED, 200)), source.loads)
    }

    @Test
    fun `when today spans spring DST then its interval is the twenty three hour local day`() = runTest {
        zone = TimeZone.of("America/New_York")
        now = Instant.parse("2026-03-08T16:00:00Z")
        useCase.execute(ObservationQuery(ObservationPeriod.TODAY)).getOrThrow()
        assertEquals(listOf(window("2026-03-08T05:00:00Z", "2026-03-09T04:00:00Z")), source.loads)
    }

    @Test
    fun `when today spans autumn DST then its interval is the twenty five hour local day`() = runTest {
        zone = TimeZone.of("America/New_York")
        now = Instant.parse("2026-11-01T17:00:00Z")
        useCase.execute(ObservationQuery(ObservationPeriod.TODAY)).getOrThrow()
        assertEquals(listOf(window("2026-11-01T04:00:00Z", "2026-11-02T05:00:00Z")), source.loads)
    }

    @Test
    fun `when last seven days cross DST then calendar subtraction is used instead of fixed hours`() = runTest {
        zone = TimeZone.of("America/New_York")
        now = Instant.parse("2026-03-08T16:00:00Z")
        useCase.execute(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS, ObservationResult.DISEASE_CANDIDATE, 18)).getOrThrow()
        assertEquals(listOf(window("2026-03-02T05:00:00Z", "2026-03-09T04:00:00Z", ObservationResult.DISEASE_CANDIDATE, 18)), source.loads)
    }

    @Test
    fun `when time and timezone change then the same use case computes fresh local bounds`() = runTest {
        useCase.execute(ObservationQuery(ObservationPeriod.TODAY)).getOrThrow()
        now = Instant.parse("2026-10-10T00:30:00Z")
        zone = TimeZone.of("America/Los_Angeles")
        useCase.execute(ObservationQuery(ObservationPeriod.TODAY)).getOrThrow()
        now = Instant.parse("2026-10-10T08:30:00Z")
        useCase.execute(ObservationQuery(ObservationPeriod.TODAY)).getOrThrow()
        assertEquals(listOf(
            window("2026-10-09T00:00:00Z", "2026-10-10T00:00:00Z"),
            window("2026-10-09T07:00:00Z", "2026-10-10T07:00:00Z"),
            window("2026-10-10T07:00:00Z", "2026-10-11T07:00:00Z"),
        ), source.loads)
    }

    @Test
    fun `when limit is outside one to two hundred then source is never queried`() = runTest {
        listOf(-1, 0, 201, Int.MAX_VALUE).forEach { limit ->
            assertInvalidHistoryInput(useCase.execute(ObservationQuery(limit = limit)))
        }
        assertEquals(emptyList(), source.loads)
    }

    @Test
    fun `when source fails then cause is preserved instead of returning an empty history`() = runTest {
        val cause = IllegalStateException("fixture history query failed")
        source.failure = cause
        val failure = assertIs<BusinessException.WarningException>(useCase.execute(ObservationQuery()).exceptionOrNull())
        assertRecoveredHistoryCause(cause, failure.cause)
        assertEquals("fixture history query failed", failure.message)
        assertEquals(listOf(ObservationWindowQuery(null, null, null, 200)), source.loads)
    }

    private fun window(from: String, until: String, result: ObservationResult? = null, limit: Int = 200) =
        ObservationWindowQuery(Instant.parse(from), Instant.parse(until), result, limit)
}
