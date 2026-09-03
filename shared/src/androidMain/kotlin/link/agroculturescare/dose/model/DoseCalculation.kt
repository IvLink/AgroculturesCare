package link.agroculturescare.dose.model

data class DoseCalculation(
    val areaHa: Double,
    val productNeeded: Double,
    val productUnit: String,
    val solutionNeeded: Double? = null
)
