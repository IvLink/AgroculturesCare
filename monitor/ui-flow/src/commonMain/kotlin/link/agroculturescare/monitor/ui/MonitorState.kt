package link.agroculturescare.monitor.ui

import link.agroculturescare.monitor.model.Detection

sealed interface MonitorState {
    data object Loading : MonitorState
    data class Loaded(val detections: List<Detection>) : MonitorState
    data class Error(val message: String) : MonitorState
}
