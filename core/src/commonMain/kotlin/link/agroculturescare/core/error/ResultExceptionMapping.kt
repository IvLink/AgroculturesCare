package link.agroculturescare.core.error

inline fun <T> Result<T>.mapException(transform: (Throwable) -> Throwable): Result<T> =
    exceptionOrNull()?.let { Result.failure(transform(it)) } ?: this
