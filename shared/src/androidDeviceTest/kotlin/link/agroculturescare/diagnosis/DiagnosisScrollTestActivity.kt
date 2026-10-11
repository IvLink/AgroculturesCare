package link.agroculturescare.diagnosis

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.serialization.json.Json
import link.agroculturescare.DiagnosisScreen
import link.agroculturescare.diagnosis.flow.DiagnosisViewModel

/** Test APK only: real screen/ViewModel, no app launch, global Koin, HTTP, camera or model loading. */
class DiagnosisScrollTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fixture = requireNotNull(DiagnosisScrollTestSession.fixture)
        val factory = viewModelFactory {
            initializer {
                DiagnosisViewModel(SavedStateHandle(mapOf("diagnosis" to Json.encodeToString(fixture.snapshot))), fixture.useCases)
            }
        }
        val model = ViewModelProvider(this, factory)[DiagnosisViewModel::class.java]
        fixture.model.set(model)
        setContent {
            val state by model.state.collectAsState()
            MaterialTheme {
                DiagnosisScreen(
                    state = state,
                    onUIEvent = model::onUIEvent,
                    cameraPreview = { error("Restored recommendations must not return to camera") },
                    modifier = Modifier.testTag("recommendations-scroll"),
                )
            }
        }
    }
}
