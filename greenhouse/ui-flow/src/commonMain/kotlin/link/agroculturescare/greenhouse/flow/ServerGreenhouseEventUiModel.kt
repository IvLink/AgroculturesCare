package link.agroculturescare.greenhouse.flow

import androidx.compose.runtime.Immutable
import link.agroculturescare.greenhouse.model.GreenhouseEvent
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.ServerEventDataQuality
import link.agroculturescare.greenhouse.model.ServerEventStatus

@Immutable
data class ServerGreenhouseEventUiModel(
    val id: String,
    val rule: GreenhouseEvent,
    val metric: GreenhouseMetric?,
    val state: ServerEventStatus,
    val quality: ServerEventDataQuality,
    val startedAt: String,
    val activatedAt: String,
    val recoveredAt: String?,
    val lastMeasuredAt: String,
    val lastValue: String,
    val threshold: String,
    val recoveryThreshold: String,
    val activationSeconds: String,
    val recoverySeconds: String,
)
