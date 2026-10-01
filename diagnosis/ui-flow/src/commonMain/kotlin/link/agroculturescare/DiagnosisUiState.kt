package link.agroculturescare

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** Что приложение делает прямо сейчас; null — ждёт действия пользователя. */
enum class Busy { PreparingKnowledge, Diagnosing, SearchingProducts, Calculating }

/**
 * Товарное предложение. Данные каталога как есть — приложение их не пересказывает и не считает.
 *
 * `@Serializable` не ради сети: предложения переживают гибель процесса вместе с остальным
 * состоянием шага (см. DiagnosisSnapshot).
 */
@Serializable
@Immutable
data class ProductOffer(val title: String, val url: String, val details: String)

/**
 * Состояние пошагового экрана.
 *
 * Один объект, который НАКАПЛИВАЕТСЯ, а не набор взаимоисключающих состояний: экран по мере
 * прохождения шагов дополняется блоками — диагноз, препараты, расчёт, — и все они остаются на
 * виду. Так это и нарисовано в плане («Что должен получить пользователь»).
 *
 * [disease] приходит из поля ввода, а когда появится детектор (Track B) — из метки распознавания.
 * Для экрана разницы нет.
 */
@Immutable
data class DiagnosisUiState(
    val busy: Busy? = Busy.PreparingKnowledge,
    /** Секунды с начала текущего шага: на телефоне ответ идёт десятки секунд, и это надо видеть. */
    val elapsedSeconds: Long = 0,
    val disease: String = "",
    val diagnosis: String? = null,
    val offers: List<ProductOffer> = emptyList(),
    /**
     * Почему препаратов нет. Не ошибка: против вируса средств не существует, и сказать это честнее,
     * чем показать случайную выдачу поиска.
     */
    val noProducts: String? = null,
    val doseFormVisible: Boolean = false,
    val calculation: String? = null,
    val error: String? = null
) {
    val canFindProducts: Boolean get() = diagnosis != null && offers.isEmpty() && noProducts == null
    val canCalculate: Boolean get() = offers.isNotEmpty() && !doseFormVisible && calculation == null
}
