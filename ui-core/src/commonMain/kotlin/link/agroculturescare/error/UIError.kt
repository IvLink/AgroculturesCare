package link.agroculturescare.error

import androidx.compose.runtime.Immutable

/** Presentation data only: no throwable, coroutine, Activity or retry callback is retained. */
@Immutable
sealed interface UIError {
    val message: String
    val id: String?
    val key: String?

    @Immutable
    data class Blocking(override val message: String, override val id: String? = null, override val key: String? = null) : UIError

    @Immutable
    data class Warning(override val message: String, override val id: String? = null, override val key: String? = null) : UIError
}
