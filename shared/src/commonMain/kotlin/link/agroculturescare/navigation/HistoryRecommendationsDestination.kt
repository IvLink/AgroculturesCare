package link.agroculturescare.navigation

import kotlinx.serialization.Serializable

@Serializable
data class HistoryRecommendationsDestination(val requestId: String, val disease: String)
