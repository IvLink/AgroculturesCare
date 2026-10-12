package link.agroculturescare.greenhouse

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.ViewModelProvider
import kotlinx.datetime.TimeZone
import link.agroculturescare.greenhouse.flow.GreenhouseDependenciesContainer
import link.agroculturescare.greenhouse.flow.GreenhouseEntryPoint
import link.agroculturescare.greenhouse.flow.GreenhouseResources
import link.agroculturescare.greenhouse.flow.GreenhouseUiMapperImpl
import link.agroculturescare.greenhouse.flow.GreenhouseViewModel
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import org.koin.compose.KoinIsolatedContext

/** Non-exported test APK Activity: real EntryPoint/DI/owner, fake telemetry only, no app/global Koin/server process. */
class GreenhouseSiteRecoveryTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fixture = requireNotNull(GreenhouseSiteTestSession.fixture)
        val container = GreenhouseDependenciesContainer(fixture.useCases, GreenhouseUiMapperImpl(TimeZone.UTC),
            GreenhouseResources(), MeasurementOrigin.SIMULATOR)
        setContent {
            KoinIsolatedContext(fixture.container) {
                MaterialTheme { GreenhouseEntryPoint(container, this@GreenhouseSiteRecoveryTestActivity, requestLocation = false) }
            }
        }
    }

    fun featureViewModel(): GreenhouseViewModel = ViewModelProvider(this)[GreenhouseViewModel::class.java]
}
