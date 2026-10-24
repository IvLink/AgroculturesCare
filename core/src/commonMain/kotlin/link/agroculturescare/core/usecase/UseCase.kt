package link.agroculturescare.core.usecase

interface UseCase<P, R> {
    /** Success/recoverable failure only. CancellationException and fatal Error must escape. */
    suspend fun execute(param: P): Result<R>
}
