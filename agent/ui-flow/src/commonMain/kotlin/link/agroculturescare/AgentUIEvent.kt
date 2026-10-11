package link.agroculturescare

sealed interface AgentUIEvent {
    data class OnAsk(val question: String) : AgentUIEvent
    data object OnCancel : AgentUIEvent
    data object OnReset : AgentUIEvent
    object OnRetry : AgentUIEvent
    object OnDismissError : AgentUIEvent
}
