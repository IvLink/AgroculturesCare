package link.agroculturescare.core.usecase

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.error.mapException
import link.agroculturescare.core.error.runCatchingCancellable

abstract class BaseUseCase<Param, Return>(
    private val context: CoroutineContext,
    private val resolver: ExceptionsResolver,
) : UseCase<Param, Return> {

    protected abstract suspend fun executeActual(param: Param): Return

    final override suspend fun execute(param: Param): Result<Return> = runCatchingCancellable {
        withContext(context) {
            executeActual(param)
        }
    }.mapException { exception ->
        resolver.resolveException(exception)
    }
}
