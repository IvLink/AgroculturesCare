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
import link.agroculturescare.scan.ScanCameraPreview
import org.koin.androidx.viewmodel.ext.android.viewModel

class MainActivity : ComponentActivity() {

    /*
     * ViewModel, а не состояние в самом Compose: ответ агента считается минуту-другую, и поворот
     * экрана посреди этого не должен ни обрывать работу, ни начинать её заново.
     */
    private val agroViewModel: AgroViewModel by viewModel()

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

            val uiState by agroViewModel.state.collectAsState()

            MainScreen(
                uiState = uiState,
                onAsk = agroViewModel::ask,
                onCancel = agroViewModel::cancel,
                onReset = agroViewModel::reset,
                cameraPreview = {
                    if (hasCameraPermission) ScanCameraPreview() else ScanPlaceholder()
                }
            )
        }
    }
}

@Preview
@Composable
fun MainScreenAndroidPreview() {
    MainScreen(
        uiState = AgroUiState.Idle,
        onAsk = {},
        onCancel = {},
        onReset = {}
    )
}
