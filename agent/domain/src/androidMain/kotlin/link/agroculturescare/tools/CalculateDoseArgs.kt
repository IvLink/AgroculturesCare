package link.agroculturescare.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import kotlinx.serialization.Serializable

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
