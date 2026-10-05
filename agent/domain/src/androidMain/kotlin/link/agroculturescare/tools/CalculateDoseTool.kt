package link.agroculturescare.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.serialization.JSONSerializer
import ai.koog.serialization.typeToken
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.dose.formatDose

class CalculateDoseTool(
    private val useCase: UseCase<CalculateDoseParams, DoseCalculation>
) : Tool<CalculateDoseArgs, String>(
    argsType = typeToken<CalculateDoseArgs>(),
    resultType = typeToken<String>(),
    name = CALCULATE_DOSE_TOOL,
    description = """
        Считает количество препарата и рабочего раствора на площадь по известной норме расхода.
        Только когда конкретное "X л/га" уже есть из справочника, поиска или вопроса. Нормы нет —
        честно скажи об этом и не вызывай.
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
        return formatDose(calculation)
    }

    override fun encodeResultToString(result: String, serializer: JSONSerializer): String = result
}
