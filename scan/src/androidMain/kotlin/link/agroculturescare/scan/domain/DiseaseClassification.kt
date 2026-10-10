package link.agroculturescare.scan.domain

sealed interface DiseaseClassification {
    data class Disease(val detection: DetectedDisease) : DiseaseClassification
    data class Healthy(val confidence: Float? = null) : DiseaseClassification
    data class Uncertain(val confidence: Float? = null) : DiseaseClassification
}
