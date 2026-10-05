package link.agroculturescare.scan.domain

fun interface LeafSuitabilityGate {
    fun evaluate(image: LeafImage): LeafSuitability
}
