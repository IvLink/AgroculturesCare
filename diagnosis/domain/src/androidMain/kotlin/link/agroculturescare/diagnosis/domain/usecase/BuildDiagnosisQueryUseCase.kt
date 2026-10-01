package link.agroculturescare.diagnosis.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.query.QueryBuilder

class BuildDiagnosisQueryUseCase(
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<String, String>(context, resolver) {
    override suspend fun executeActual(param: String): String = QueryBuilder.diagnosisQuery(param)
}
