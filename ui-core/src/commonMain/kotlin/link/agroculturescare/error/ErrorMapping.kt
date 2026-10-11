package link.agroculturescare.error

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.rethrowIfUnrecoverable

fun Throwable.toUIError(fallbackMessage: String = ""): UIError {
    rethrowIfUnrecoverable()
    val message = message?.takeIf(String::isNotBlank) ?: fallbackMessage
    val business = this as? BusinessException
    return if (business is BusinessException.BlockingException) UIError.Blocking(message, business.id, business.key)
    else UIError.Warning(message, business?.id, business?.key)
}

/** Missing mandatory dependencies can fail before the UseCase boundary is reached. */
fun Throwable.asBlockingUIError(fallbackMessage: String = ""): UIError.Blocking {
    val error = toUIError(fallbackMessage)
    return UIError.Blocking(error.message, error.id, error.key)
}

fun UIError.asWarning(): UIError.Warning = UIError.Warning(message, id, key)

/** A refresh may fail while an earlier successful payload is still usable. */
fun Throwable.toLoadUIError(hasContent: Boolean, fallbackMessage: String = ""): UIError {
    val error = if (this is BusinessException) toUIError(fallbackMessage) else asBlockingUIError(fallbackMessage)
    return if (hasContent) error.asWarning() else error
}
