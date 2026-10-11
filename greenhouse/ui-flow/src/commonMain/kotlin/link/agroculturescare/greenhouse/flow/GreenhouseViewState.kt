package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario

@Immutable
data class GreenhouseViewState(
    val isLoading: Boolean = false,
    val scenario: GreenhouseScenario = GreenhouseScenario.NORMAL,
    val selectedMetric: GreenhouseMetric = GreenhouseMetric.AIR_TEMPERATURE,
    val data: GreenhouseDashboardUiModel? = null,
    val uiError: GreenhouseUIError? = null,
    val blockingError: GreenhouseUIError? = null,
    val locationStatus: GreenhouseLocationStatus = GreenhouseLocationStatus.NEEDS_PERMISSION,
)
