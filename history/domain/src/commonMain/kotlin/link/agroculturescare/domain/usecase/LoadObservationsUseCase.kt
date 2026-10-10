package link.agroculturescare.domain.usecase

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.data.repository.HistoryRepository
import link.agroculturescare.domain.HistoryClockProvider
import link.agroculturescare.domain.HistoryTimeZoneProvider
import link.agroculturescare.history.model.*
import kotlin.coroutines.CoroutineContext

class LoadObservationsUseCase(
    private val repository: HistoryRepository,
    private val clockProvider: HistoryClockProvider,
    private val timeZoneProvider: HistoryTimeZoneProvider,
    context: CoroutineContext,
    resolver: ExceptionsResolver,
) : BaseUseCase<ObservationQuery, List<Observation>>(context, resolver) {
    override suspend fun executeActual(param: ObservationQuery): List<Observation> {
        require(param.limit in 1..200)
        val zone = timeZoneProvider.current()
        val today = clockProvider.now().toLocalDateTime(zone).date
        val from = when (param.period) {
            ObservationPeriod.ALL -> null
            ObservationPeriod.TODAY -> today.atStartOfDayIn(zone)
            ObservationPeriod.LAST_SEVEN_DAYS -> (today - DatePeriod(days = 6)).atStartOfDayIn(zone)
        }
        val until = if (param.period == ObservationPeriod.ALL) null else (today + DatePeriod(days = 1)).atStartOfDayIn(zone)
        return repository.load(ObservationWindowQuery(from, until, param.result, param.limit))
    }
}
