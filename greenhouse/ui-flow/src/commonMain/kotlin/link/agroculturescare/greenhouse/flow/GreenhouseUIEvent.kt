package link.agroculturescare.greenhouse.flow

import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod

sealed interface GreenhouseUIEvent {
    object OnRefresh : GreenhouseUIEvent
    object OnRequestLocation : GreenhouseUIEvent
    object OnEnablePush : GreenhouseUIEvent
    object OnDisablePush : GreenhouseUIEvent
    object OnPairSite : GreenhouseUIEvent
    data class OnAccessCodeChanged(val code: String) : GreenhouseUIEvent
    data class OnPairingCodeChanged(val code: String) : GreenhouseUIEvent
    data class OnHistoryPeriodSelected(val period: GreenhouseHistoryPeriod) : GreenhouseUIEvent
    data class OnScenarioSelected(val scenario: GreenhouseScenario) : GreenhouseUIEvent
    data class OnMetricSelected(val metric: GreenhouseMetric) : GreenhouseUIEvent
}
