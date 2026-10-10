package link.agroculturescare.scan.domain

fun interface LeafSuitabilityGate {
    fun evaluate(image: LeafImage): LeafSuitability
    val modelId: String get() = "unknown"
}
