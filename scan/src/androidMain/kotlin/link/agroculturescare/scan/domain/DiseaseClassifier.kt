package link.agroculturescare.scan.domain

fun interface DiseaseClassifier {
    fun detect(image: LeafImage): DiseaseClassification
    val modelId: String get() = "unknown"
}
