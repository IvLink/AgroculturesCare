package link.agroculturescare.diagnosis.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
import link.agroculturescare.query.QueryBuilder

class BuildProductSearchQueryUseCase(
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<BuildProductSearchParams, String?>(context, resolver) {
    override suspend fun executeActual(param: BuildProductSearchParams): String? =
        QueryBuilder.productQuery(param.disease, param.documents)
}
