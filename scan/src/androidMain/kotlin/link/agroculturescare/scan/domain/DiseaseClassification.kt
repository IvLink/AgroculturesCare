package link.agroculturescare.scan.domain

sealed interface DiseaseClassification {
    data class Disease(val detection: DetectedDisease) : DiseaseClassification
    data object Healthy : DiseaseClassification
    data object Uncertain : DiseaseClassification
}
