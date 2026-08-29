package link.agroculturescare.core.usecase

interface UseCase<P, R> {
    suspend fun execute(param: P): Result<R>
}
