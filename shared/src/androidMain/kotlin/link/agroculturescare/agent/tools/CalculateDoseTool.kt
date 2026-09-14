package link.agroculturescare.agent.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONSerializer
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.dose.formatDose

@Serializable
data class CalculateDoseArgs(
    @property:LLMDescription("Размер площади")
    val areaValue: Double,
    @property:LLMDescription("\"m2\", \"sotka\" (100 м²) или \"ha\"")
    val areaUnit: String,
    @property:LLMDescription("Норма расхода НА ГЕКТАР: для \"2 л/га\" это 2.0")
    val doseRatePerHa: Double,
    @property:LLMDescription("Единица препарата: \"l\", \"ml\", \"kg\" или \"g\" (только подпись)")
    val doseUnit: String,
    @property:LLMDescription("Рабочий раствор, л/га: для \"300 л/га\" это 300.0")
    val workingSolutionRatePerHaL: Double? = null
)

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
