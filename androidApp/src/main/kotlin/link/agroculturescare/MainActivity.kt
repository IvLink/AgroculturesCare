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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.ContextCompat
import link.agroculturescare.scan.ScanCameraPreview
import link.agroculturescare.scan.detector.OnnxLeafDetector
import link.agroculturescare.scan.domain.NoOpLeafDetector
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {

    /*
     * ViewModel, а не состояние в самом Compose: ответ агента считается минуту-другую, и поворот
     * экрана посреди этого не должен ни обрывать работу, ни начинать её заново.
     */
    private val diagnosisViewModel: DiagnosisViewModel by viewModel()
    private val agentViewModel: AgentViewModel by viewModel()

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
            val leafDetector = remember {
                OnnxLeafDetector.fromFileOrNull(applicationContext) ?: NoOpLeafDetector
            }
            DisposableEffect(leafDetector) {
                onDispose { (leafDetector as? AutoCloseable)?.close() }
            }

            MainScreen(
                diagnosis = diagnosis,
                onDiagnose = diagnosisViewModel::diagnose,
                onFindProducts = diagnosisViewModel::findProducts,
                onShowDoseForm = diagnosisViewModel::showDoseForm,
                onCalculate = diagnosisViewModel::calculate,
                onResetDiagnosis = diagnosisViewModel::reset,
                agent = agent,
                onAsk = agentViewModel::ask,
                onCancelAgent = agentViewModel::cancel,
                onResetAgent = agentViewModel::reset,
                cameraPreview = {
                    if (hasCameraPermission) {
                        ScanCameraPreview(
                            detector = leafDetector,
                            onDiseaseDetected = { diagnosisViewModel.diagnose(it.name) }
                        )
                    } else {
                        ScanPlaceholder()
                    }
                }
            )
        }
    }
}

@Preview
@Composable
fun MainScreenAndroidPreview() {
    MainScreen(
        diagnosis = DiagnosisUiState(busy = null),
        onDiagnose = {},
        onFindProducts = {},
        onShowDoseForm = {},
        onCalculate = { _, _, _, _ -> },
        onResetDiagnosis = {},
        agent = AgentUiState.Idle,
        onAsk = {},
        onCancelAgent = {},
        onResetAgent = {}
    )
}
