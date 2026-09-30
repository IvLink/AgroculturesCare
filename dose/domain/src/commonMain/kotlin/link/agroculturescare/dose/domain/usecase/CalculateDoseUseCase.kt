package link.agroculturescare.dose.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation

private val VALID_AREA_UNITS = setOf("m2", "sotka", "ha")

/**
 * Считает количество препарата (и, опционально, рабочего раствора) на заданную площадь по
 * известной норме расхода на гектар. Норма расхода должна прийти от вызывающей стороны (RAG,
 * веб-поиск или сам пользователь) — юзкейс только считает, он её не ищет и не хранит.
 */
class CalculateDoseUseCase(
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<CalculateDoseParams, DoseCalculation>(context, resolver) {

    override suspend fun executeActual(param: CalculateDoseParams): DoseCalculation {
        val areaUnit = param.areaUnit.trim().lowercase()
        require(areaUnit in VALID_AREA_UNITS) {
            "Неизвестная единица площади \"${param.areaUnit}\". Допустимые значения areaUnit: m2, sotka, ha."
        }
        require(param.areaValue > 0.0) { "Площадь (areaValue) должна быть больше нуля." }
        require(param.doseRatePerHa > 0.0) { "Норма расхода (doseRatePerHa) должна быть больше нуля." }

        val areaHa = when (areaUnit) {
            "m2" -> param.areaValue / 10_000.0
            "sotka" -> param.areaValue / 100.0
            else -> param.areaValue
        }

        return DoseCalculation(
            areaHa = areaHa,
            productNeeded = param.doseRatePerHa * areaHa,
            productUnit = param.doseUnit,
            solutionNeeded = param.workingSolutionRatePerHaL?.takeIf { it > 0.0 }?.let { it * areaHa }
        )
    }
}
