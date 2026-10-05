package link.agroculturescare

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * Товарное предложение. Данные каталога как есть — приложение их не пересказывает и не считает.
 *
 * `@Serializable` не ради сети: предложения переживают гибель процесса вместе с остальным
 * состоянием шага (см. DiagnosisSnapshot).
 */
@Serializable
@Immutable
data class ProductOffer(val title: String, val url: String, val details: String)
