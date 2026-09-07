package link.agroculturescare.agent.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONSerializer
import ai.koog.serialization.typeToken
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.Serializable
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation

@Serializable
data class CalculateDoseArgs(
    @property:LLMDescription("Размер площади")
    val areaValue: Double,
    @property:LLMDescription("Единица площади: \"m2\" (кв. метры), \"sotka\" (сотки, 1 сотка = 100 м²) или \"ha\" (гектары)")
    val areaUnit: String,
    @property:LLMDescription("Норма расхода препарата НА ОДИН ГЕКТАР, например для \"2 л/га\" это 2.0")
    val doseRatePerHa: Double,
    @property:LLMDescription("Единица препарата для вывода: \"l\", \"ml\", \"kg\" или \"g\" (только подпись, не конвертируется)")
    val doseUnit: String,
    @property:LLMDescription("Опционально: норма расхода рабочего раствора в литрах на гектар, например для \"300 л/га\" это 300.0")
    val workingSolutionRatePerHaL: Double? = null
)

class CalculateDoseTool(
    private val useCase: CalculateDoseUseCase
) : Tool<CalculateDoseArgs, String>(
    argsType = typeToken<CalculateDoseArgs>(),
    resultType = typeToken<String>(),
    name = CALCULATE_DOSE_TOOL,
    description = """
        Считает количество препарата (и, опционально, рабочего раствора) на заданную площадь по
        известной норме расхода. Используй ТОЛЬКО когда у тебя уже есть КОНКРЕТНАЯ норма расхода
        (из searchKnowledge, webSearch или напрямую из вопроса пользователя). Не выдумывай норму
        расхода из общих знаний — если конкретного числа "X л/га" нигде нет, честно скажи
        пользователю, что нормы расхода нет, и не вызывай этот инструмент.
    """.trimIndent()
) {

    override suspend fun execute(args: CalculateDoseArgs): String {
        val params = CalculateDoseParams(
            areaValue = args.areaValue,
            areaUnit = args.areaUnit,
            doseRatePerHa = args.doseRatePerHa,
            doseUnit = args.doseUnit,
            workingSolutionRatePerHaL = args.workingSolutionRatePerHaL
        )
        val calculation = useCase.execute(params).getOrElse { exception ->
            return "Ошибка расчёта: ${exception.message}"
        }
        return formatResult(calculation, args.doseUnit)
    }

    override fun encodeResultToString(result: String, serializer: JSONSerializer): String = result
}

private fun formatResult(calculation: DoseCalculation, doseUnit: String): String = buildString {
    append("Площадь: ${formatNumber(calculation.areaHa)} га\n")
    append("Требуется препарата: ${formatNumber(calculation.productNeeded)} ${calculation.productUnit}")
    calculation.solutionNeeded?.let { solution ->
        append("\nТребуется рабочего раствора: ${formatNumber(solution)} л")
    }
}

private fun formatNumber(value: Double): String =
    BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
