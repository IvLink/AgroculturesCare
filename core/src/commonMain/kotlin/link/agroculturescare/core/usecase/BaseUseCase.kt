package link.agroculturescare.core.usecase

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.error.mapException
import link.agroculturescare.core.error.rethrowIfUnrecoverable

abstract class BaseUseCase<Param, Return>(
    private val context: CoroutineContext,
    private val resolver: ExceptionsResolver,
) : UseCase<Param, Return> {

    protected abstract suspend fun executeActual(param: Param): Return

    final override suspend fun execute(param: Param): Result<Return> = runCatching {
        withContext(context) {
            executeActual(param)
        }
    }.mapException { exception ->
        exception.rethrowIfUnrecoverable()
        resolver.resolveException(exception)
    }
}
