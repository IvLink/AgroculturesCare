package link.agroculturescare.dose

import kotlin.test.Test
import kotlin.test.assertEquals
import link.agroculturescare.dose.model.DoseCalculation

internal class DoseFormattingTest {
    @Test
    fun formatsSharedDomainResultForDiagnosisAndAgentInReadableUnits() {
        val output = formatDose(
            DoseCalculation(areaHa = 0.1, productNeeded = 0.2, productUnit = "l", solutionNeeded = 30.0)
        )

        assertEquals(
            "Площадь: 0.1 га\nТребуется препарата: 0.2 л\nТребуется рабочего раствора: 30 л",
            output
        )
    }
}
