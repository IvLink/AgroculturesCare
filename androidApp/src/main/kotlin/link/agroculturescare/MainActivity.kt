package link.agroculturescare

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.ContextCompat
import link.agroculturescare.agent.flow.AgentViewModel
import link.agroculturescare.diagnosis.flow.DiagnosisViewModel
import link.agroculturescare.scan.ScanAnalyzerFactory
import link.agroculturescare.scan.ScanCameraPreview
import link.agroculturescare.scan.ScanCaptureButton
import link.agroculturescare.scan.ScanFeedback
import link.agroculturescare.scan.flow.ScanEffect
import link.agroculturescare.scan.flow.ScanUIEvent
import link.agroculturescare.scan.flow.ScanViewModel
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {

    /*
     * ViewModel, а не состояние в самом Compose: ответ агента считается минуту-другую, и поворот
     * экрана посреди этого не должен ни обрывать работу, ни начинать её заново.
     */
    private val diagnosisViewModel: DiagnosisViewModel by viewModel()
    private val agentViewModel: AgentViewModel by viewModel()
    private val scanViewModel: ScanViewModel by viewModel()
    private val scanAnalyzerFactory: ScanAnalyzerFactory by inject()

    private val imageAnalyzerDelegate = lazy {
        scanAnalyzerFactory.create(scanViewModel::onUIEvent)
    }
    private val imageAnalyzer by imageAnalyzerDelegate

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            var hasCameraPermission by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }
            val requestPermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted -> hasCameraPermission = granted }

            LaunchedEffect(Unit) {
                if (!hasCameraPermission) {
                    requestPermission.launch(Manifest.permission.CAMERA)
                }
            }

            val diagnosis by diagnosisViewModel.state.collectAsState()
            val agent by agentViewModel.state.collectAsState()
            val scan by scanViewModel.viewState.collectAsState()

            LaunchedEffect(scanViewModel) {
                scanViewModel.effects.collect { effect ->
                    when (effect) {
                        is ScanEffect.DiagnoseDisease -> diagnosisViewModel.onUIEvent(
                            DiagnosisUIEvent.OnDiagnose(effect.disease)
                        )
                    }
                }
            }

            MainScreen(
                diagnosis = diagnosis,
                onDiagnosisUIEvent = { event ->
                    if (event is DiagnosisUIEvent.OnDiagnose || event == DiagnosisUIEvent.OnReset) {
                        if (imageAnalyzerDelegate.isInitialized()) imageAnalyzer.cancelCapture()
                        scanViewModel.onUIEvent(ScanUIEvent.OnResetScan)
                    }
                    diagnosisViewModel.onUIEvent(event)
                },
                agent = agent,
                onAgentUIEvent = agentViewModel::onUIEvent,
                cameraPreview = {
                    if (hasCameraPermission) {
                        ScanCameraPreview(
                            viewState = scan,
                            analyzer = imageAnalyzer,
                            onUIEvent = scanViewModel::onUIEvent
                        )
                    } else {
                        ScanPlaceholder()
                    }
                },
                cameraAction = if (hasCameraPermission) {
                    { centerYFraction ->
                        ScanCaptureButton(
                            viewState = scan,
                            onCaptureRequested = {
                                scanViewModel.onCaptureRequested {
                                    imageAnalyzer.requestCapture(centerYFraction)
                                }
                            },
                        )
                    }
                } else null,
                cameraFeedback = if (hasCameraPermission) {
                    {
                        ScanFeedback(viewState = scan, onUIEvent = scanViewModel::onUIEvent)
                    }
                } else null
            )
        }
    }

    override fun onDestroy() {
        if (imageAnalyzerDelegate.isInitialized()) imageAnalyzer.close()
        super.onDestroy()
    }
}

@Preview
@Composable
fun MainScreenAndroidPreview() {
    MainScreen(
        diagnosis = DiagnosisUiState(busy = null),
        onDiagnosisUIEvent = {},
        agent = AgentUiState.Idle,
        onAgentUIEvent = {}
    )
}
