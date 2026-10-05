package link.agroculturescare.monitor.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import link.agroculturescare.monitor.domain.MonitorApi

class MonitorViewModel(private val api: MonitorApi) : ViewModel() {

    private val _state = MutableStateFlow<MonitorState>(MonitorState.Loading)
    val state: StateFlow<MonitorState> = _state.asStateFlow()

    init {
        loadDetections()
    }

    fun loadDetections() {
        viewModelScope.launch {
            _state.value = MonitorState.Loading
            try {
                val detections = api.getDetections(limit = 20)
                _state.value = MonitorState.Loaded(detections)
            } catch (e: Exception) {
                _state.value = MonitorState.Error(e.message ?: "Не удалось загрузить обнаружения")
            }
        }
    }

    fun onRefresh() = loadDetections()
}
