package link.agroculturescare.navigation

import kotlinx.serialization.Serializable

@Serializable
internal data class DiagnosisDestination(val requestId: String, val disease: String)
