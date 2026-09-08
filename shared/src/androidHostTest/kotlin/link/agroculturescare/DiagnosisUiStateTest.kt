package link.agroculturescare

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/*
 * Порядок шагов держится на этих двух признаках: кнопка следующего шага появляется только когда
 * предыдущий отработал. Если они соврут, пользователь либо упрётся в мёртвую кнопку, либо не увидит
 * живую.
 */
class DiagnosisUiStateTest {

    @Test
    fun offersNoProductSearchBeforeTheDiagnosis() {
        assertFalse(DiagnosisUiState(busy = null).canFindProducts)
    }

    @Test
    fun offersProductSearchOnceTheDiagnosisIsThere() {
        val state = DiagnosisUiState(busy = null, disease = "фитофтороз", diagnosis = "возбудитель...")

        assertTrue(state.canFindProducts)
        assertFalse(state.canCalculate, "Считать пока нечего: предложений ещё нет")
    }

    /** Поиск уже отработал — предлагать его снова незачем. */
    @Test
    fun stopsOfferingTheSearchOnceOffersArrived() {
        val state = DiagnosisUiState(
            busy = null,
            diagnosis = "возбудитель...",
            offers = listOf(ProductOffer("Свитч", "https://a", "450 грн"))
        )

        assertFalse(state.canFindProducts)
        assertTrue(state.canCalculate)
    }

    /*
     * Против вируса препаратов нет, и это не ошибка. Кнопка поиска после такого ответа исчезает:
     * предлагать искать то, чего не существует, — обман.
     */
    @Test
    fun stopsOfferingTheSearchWhenThereIsNothingToBuy() {
        val state = DiagnosisUiState(busy = null, diagnosis = "вирус...", noProducts = "препаратов нет")

        assertFalse(state.canFindProducts)
    }

    @Test
    fun hidesTheCalculatorWhileTheFormIsOpenAndAfterTheResult() {
        val withOffers = DiagnosisUiState(
            busy = null,
            diagnosis = "возбудитель...",
            offers = listOf(ProductOffer("Свитч", "https://a", ""))
        )

        assertFalse(withOffers.copy(doseFormVisible = true).canCalculate, "Форма уже открыта")
        assertFalse(withOffers.copy(calculation = "10 л").canCalculate, "Уже посчитано")
    }
}
