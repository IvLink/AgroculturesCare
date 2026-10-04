package link.agroculturescare.scan.flow

import link.agroculturescare.AppStrings
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import link.agroculturescare.CameraFocusOverlay
import link.agroculturescare.ScanPlaceholder
import link.agroculturescare.cameraFocusBounds
import link.agroculturescare.scan.ScanAnalyzerFactory
import link.agroculturescare.scan.ScanCameraPreview
import link.agroculturescare.scan.ScanCaptureButton
import link.agroculturescare.scan.ScanFeedback

fun interface ScanExternalNavigator { fun diagnose(disease: String) }
class ScanDependenciesContainer(val analyzerFactory: ScanAnalyzerFactory, val externalNavigator: ScanExternalNavigator)

/** Owns permission, CameraX, analyzer lifetime and the scan ViewModel. */
@Composable
fun ScanEntryPoint(container: ScanDependenciesContainer, owner: ViewModelStoreOwner) {
    val viewModel: ScanViewModel = viewModel(viewModelStoreOwner = owner) { ScanViewModel() }
    val state by viewModel.viewState.collectAsState()
    val navigator by rememberUpdatedState(container.externalNavigator)
    val analyzer = remember(viewModel) { container.analyzerFactory.create(viewModel::onUIEvent) }
    DisposableEffect(analyzer) { onDispose { analyzer.cancelCapture(); analyzer.close() } }
    LaunchedEffect(viewModel) {
        viewModel.onUIEvent(ScanUIEvent.OnResetScan)
        viewModel.effects.collect { effect ->
            when (effect) { is ScanEffect.DiagnoseDisease -> navigator.diagnose(effect.disease) }
        }
    }
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context,
        Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var bottomHeight by remember { mutableIntStateOf(0) }
    val frame = cameraFocusBounds(viewport.width.toFloat(), viewport.height.toFloat(), 0f, bottomHeight.toFloat())
    val center = if (viewport.height > 0) (frame.top + frame.side / 2) / viewport.height else 0.5f
    Box(Modifier.fillMaxSize().onSizeChanged { viewport = it }) {
        if (granted) {
            ScanCameraPreview(state, analyzer, viewModel::onUIEvent)
            CameraFocusOverlay(frame, Modifier.matchParentSize())
        } else ScanPlaceholder()
        Column(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().imePadding()
            .padding(16.dp).onSizeChanged { bottomHeight = it.height }) {
            if (granted) {
                ScanFeedback(state, viewModel::onUIEvent)
                Spacer(Modifier.height(12.dp))
                ScanCaptureButton(state, { viewModel.onCaptureRequested { analyzer.requestCapture(center) } })
            } else {
                Button(onClick = { permission.launch(Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth()) {
                    Text(AppStrings.scanCameraPermission)
                }
            }
        }
    }
}
