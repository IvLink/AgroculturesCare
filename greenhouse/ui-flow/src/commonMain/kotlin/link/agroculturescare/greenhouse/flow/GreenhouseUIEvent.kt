package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario

sealed interface GreenhouseUIEvent {
    object OnRefresh : GreenhouseUIEvent
    object OnRequestLocation : GreenhouseUIEvent
    object OnEnablePush : GreenhouseUIEvent
    object OnDisablePush : GreenhouseUIEvent
    data class OnPairingCodeChanged(val code: String) : GreenhouseUIEvent
    data class OnScenarioSelected(val scenario: GreenhouseScenario) : GreenhouseUIEvent
    data class OnMetricSelected(val metric: GreenhouseMetric) : GreenhouseUIEvent
}
