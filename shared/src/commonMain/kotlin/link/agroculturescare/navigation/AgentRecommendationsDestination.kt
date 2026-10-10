package link.agroculturescare.navigation

import kotlinx.serialization.Serializable

@Serializable
data class AgentRecommendationsDestination(val requestId: String, val disease: String)
