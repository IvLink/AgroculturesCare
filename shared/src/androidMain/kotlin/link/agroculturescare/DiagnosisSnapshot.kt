package link.agroculturescare

import kotlinx.serialization.Serializable
import link.agroculturescare.rag.model.RetrievedDocument

/**
 * То, что пошаговый экран обязан пережить, если систему не устроит наша память.
 *
 * Зачем вообще. Пользователь нажимает ссылку магазина, открывается Chrome — и наш процесс с
 * загруженной Gemma (1.4 ГБ RSS, oom_score_adj 700 в фоне) сносит lowmemorykiller. Замерено на
 * POCO F3 дословно: «Kill 'link.agroculturescare' (25180) ... to free 1411032kB rss; reason: device
 * is in direct reclaim and thrashing (51%)». Возврат в приложение поднимает процесс заново, и без
 * снимка минутный ответ и найденные предложения теряются.
 *
 * Поэтому это не «кэш», а восстановление после гибели процесса: снимок уезжает в SavedStateHandle,
 * который система сохраняет вне процесса и возвращает при перезапуске задачи.
 *
 * Что НЕ сохраняется и почему:
 *  - [Busy] и счётчик секунд: работавшая корутина умерла вместе с процессом, и показывать «Ищу...»
 *    после восстановления значит врать — там никто уже не ищет;
 *  - [DiagnosisUiState.error]: сообщение об ошибке относилось к попытке, которой больше нет;
 *  - состояние до диагноза: восстанавливать пустой экран незачем, [of] отдаёт null.
 *
 * [documents] нужны шагу 2: товарный запрос строится из метаданных найденной записи
 * ([link.agroculturescare.query.QueryBuilder]), а не из текста ответа модели.
 */
@Serializable
data class DiagnosisSnapshot(
    val disease: String,
    val diagnosis: String,
    val documents: List<RetrievedDocument> = emptyList(),
    val offers: List<ProductOffer> = emptyList(),
    val noProducts: String? = null,
    val doseFormVisible: Boolean = false,
    val calculation: String? = null
) {

    /** Состояние, готовое к показу: шагов в работе нет, кнопки следующих шагов считаются заново. */
    fun toState(): DiagnosisUiState = DiagnosisUiState(
        busy = null,
        disease = disease,
        diagnosis = diagnosis,
        offers = offers,
        noProducts = noProducts,
        doseFormVisible = doseFormVisible,
        calculation = calculation
    )

    companion object {

        /** Снимок или null, если сохранять ещё нечего — диагноза нет. */
        fun of(state: DiagnosisUiState, documents: List<RetrievedDocument>): DiagnosisSnapshot? {
            val diagnosis = state.diagnosis ?: return null
            return DiagnosisSnapshot(
                disease = state.disease,
                diagnosis = diagnosis,
                documents = documents,
                offers = state.offers,
                noProducts = state.noProducts,
                doseFormVisible = state.doseFormVisible,
                calculation = state.calculation
            )
        }
    }
}
