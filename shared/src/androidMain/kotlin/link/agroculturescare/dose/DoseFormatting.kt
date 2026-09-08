package link.agroculturescare.dose

import java.math.BigDecimal
import java.math.RoundingMode
import link.agroculturescare.dose.model.DoseCalculation

/**
 * Как расчёт показывается человеку.
 *
 * Общий для обоих потоков: пошагового экрана и инструмента агента. Держать два форматирования
 * одного и того же расчёта значит рано или поздно показать пользователю два разных ответа на
 * один вопрос.
 */
fun formatDose(calculation: DoseCalculation): String = buildString {
    append("Площадь: ${formatNumber(calculation.areaHa)} га\n")
    append("Требуется препарата: ${formatNumber(calculation.productNeeded)} ${calculation.productUnit}")
    calculation.solutionNeeded?.let { solution ->
        append("\nТребуется рабочего раствора: ${formatNumber(solution)} л")
    }
}

private fun formatNumber(value: Double): String =
    BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
