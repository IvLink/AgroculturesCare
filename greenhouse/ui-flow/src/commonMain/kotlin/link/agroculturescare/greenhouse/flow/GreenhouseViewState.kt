package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod

@Immutable
data class GreenhouseViewState(
    val isLoading: Boolean = false,
    val scenario: GreenhouseScenario = GreenhouseScenario.NORMAL,
    val selectedMetric: GreenhouseMetric = GreenhouseMetric.AIR_TEMPERATURE,
    val data: GreenhouseDashboardUiModel? = null,
    val uiError: GreenhouseUIError? = null,
    val blockingError: GreenhouseUIError? = null,
    val locationStatus: GreenhouseLocationStatus = GreenhouseLocationStatus.NEEDS_PERMISSION,
    val measurementOrigin: MeasurementOrigin = MeasurementOrigin.DEMO,
    val pushStatus: PushUIState? = null,
    val pairingCode: String = "",
    val isPushBusy: Boolean = false,
    val pushAwaitingPermission: Boolean = false,
    val pushError: PushUIError? = null,
    val notificationRefreshPending: Boolean = false,
    val historyPeriod: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY,
    val hasAccessEnrollment: Boolean = false,
    val siteAuthorized: Boolean = false,
    val accessCode: String = "",
    val isAccessBusy: Boolean = false,
    val accessError: SiteAccessUIError? = null,
)
