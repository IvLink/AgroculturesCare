package link.agroculturescare

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.error.UIError

/*
 * Живой сбой, ради которого это существует: пользователь нажимает ссылку магазина, открывается
 * Chrome, и lowmemorykiller сносит наш процесс («Kill 'link.agroculturescare' ... to free
 * 1411032kB rss», POCO F3). Возврат в приложение поднимает всё заново, и минутный ответ пропадает.
 */
class DiagnosisSnapshotTest {

    private val documents = listOf(
        RetrievedDocument(
            text = "Переносчик возбудителя болезни:\nБелокрылка (Bemisia tabaci)",
            relevance = 0.87f,
            section = "Переносчик возбудителя болезни",
            title = "Желтая курчавость листьев томата"
        )
    )

    private val finished = DiagnosisUiState(
        busy = null,
        disease = "жёлтая курчавость",
        diagnosis = "**Меры борьбы:** борьба с белокрылкой",
        offers = listOf(ProductOffer("Актара 4 г", "https://rozetka.com.ua/p1", "Цена: 41,00 грн")),
        calculation = "0,2 л"
    )

    @Test
    fun survivesTheTripThroughJson() {
        val snapshot = DiagnosisSnapshot.of(finished, documents)!!

        val restored = Json.decodeFromString<DiagnosisSnapshot>(Json.encodeToString(snapshot))

        assertEquals(snapshot, restored)
    }

    /** Шагу 2 нужны метаданные записи, а не текст ответа: без них товарный запрос не построить. */
    @Test
    fun keepsTheReferenceEntryTheProductQueryIsBuiltFrom() {
        val snapshot = DiagnosisSnapshot.of(finished, documents)!!

        val restored = Json.decodeFromString<DiagnosisSnapshot>(Json.encodeToString(snapshot))

        assertEquals(documents, restored.documents)
    }

    @Test
    fun bringsBackEverythingTheUserCouldSee() {
        val restored = DiagnosisSnapshot.of(finished, documents)!!.toState()

        assertEquals(finished.disease, restored.disease)
        assertEquals(finished.diagnosis, restored.diagnosis)
        assertEquals(finished.offers, restored.offers)
        assertEquals(finished.calculation, restored.calculation)
    }

    /*
     * Корутина шага умерла вместе с процессом. Показать «Ищу препараты, 12 с» после восстановления
     * значит соврать: никто уже не ищет, и счётчик никогда не сдвинется.
     */
    @Test
    fun doesNotBringBackWorkThatIsNoLongerRunning() {
        val searching = finished.copy(busy = Busy.SearchingProducts, elapsedSeconds = 12)

        val restored = DiagnosisSnapshot.of(searching, documents)!!.toState()

        assertNull(restored.busy)
        assertEquals(0, restored.elapsedSeconds)
    }

    /** Ошибка относилась к попытке, которой больше нет. */
    @Test
    fun doesNotBringBackAnErrorFromThePreviousLife() {
        val failed = finished.copy(uiError = UIError.Warning("Не получилось", "attempt-id", "attempt-key"), canRetryError = true)

        val restored = DiagnosisSnapshot.of(failed, documents)!!.toState()
        assertNull(restored.uiError)
        assertEquals(false, restored.canRetryError)
    }

    /** До диагноза сохранять нечего: пустой экран — это камера, её восстанавливать не надо. */
    @Test
    fun savesNothingBeforeTheDiagnosis() {
        assertNull(DiagnosisSnapshot.of(DiagnosisUiState(busy = null), emptyList()))
    }
}
