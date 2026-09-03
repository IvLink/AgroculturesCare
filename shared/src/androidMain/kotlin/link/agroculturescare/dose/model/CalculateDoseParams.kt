package link.agroculturescare.dose.model

data class CalculateDoseParams(
    val areaValue: Double,
    val areaUnit: String,
    val doseRatePerHa: Double,
    val doseUnit: String,
    val workingSolutionRatePerHaL: Double? = null
)
