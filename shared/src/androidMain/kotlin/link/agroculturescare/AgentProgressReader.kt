package link.agroculturescare

import kotlinx.coroutines.flow.StateFlow
import link.agroculturescare.agent.model.AgentRunProgress

interface AgentProgressReader {
    val state: StateFlow<AgentRunProgress>
}
