package link.agroculturescare.greenhouse

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.lifecycle.ViewModelProvider
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.greenhouse.flow.GreenhouseDependenciesContainer
import link.agroculturescare.greenhouse.flow.GreenhouseEntryPoint
import link.agroculturescare.greenhouse.flow.GreenhouseResources
import link.agroculturescare.greenhouse.flow.GreenhouseUiMapperImpl
import link.agroculturescare.greenhouse.flow.GreenhouseViewModel
import link.agroculturescare.greenhouse.flow.di.greenhouseUiFlowModule
import org.koin.compose.KoinApplication
import link.agroculturescare.greenhouse.model.*
import kotlin.time.Instant

/** Test APK only, also launchable manually. Real presentation with one fixed source payload.
 * Does not reproduce demo-source logic or start the app, network, or Gemma.
 * Koin is composition-local and contains only the presentation module.
 */
class GreenhouseScreenSmokeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val measuredAt = Instant.parse("2026-10-07T12:00:00Z")
        val basePayload = GreenhouseSnapshot(
            readings = listOf(
                SensorReading(GreenhouseMetric.AIR_TEMPERATURE, 28.4, measuredAt, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.AIR_HUMIDITY, 66.7, measuredAt, SensorStatus.CURRENT),
                SensorReading(GreenhouseMetric.SOIL_TEMPERATURE, 13.2, measuredAt, SensorStatus.STALE),
                SensorReading(GreenhouseMetric.SOIL_MOISTURE, null, null, SensorStatus.NOT_INSTALLED),
            ),
            history = emptyList(),
            weather = WeatherOverview(measuredAt, 22.3, 57.8, emptyList()),
        )
        val payload = if (!intent.getBooleanExtra("usb_fixture",false)) basePayload else basePayload.copy(
            readings=basePayload.readings.map { it.copy(value=null,measuredAt=null,status=SensorStatus.WAITING) },
            weather=null,measurementOrigin=MeasurementOrigin.FIXTURE,connectionStatus=SiteConnectionStatus.WAITING,
            eventsConfigured=true,serverEvents=listOf(ServerGreenhouseEvent(
                "software-usb-episode","zone-1","pico-fixture-test","pico-fixture-test-usb",null,null,
                GreenhouseEvent.USB_DISCONNECTED,ServerEventStatus.ACTIVE,measuredAt,measuredAt,null,measuredAt,null,
                ServerEventDataQuality.CURRENT,null,null,30,15)))
        val loader = object : UseCase<LoadGreenhouseParams, GreenhouseSnapshot> {
            override suspend fun execute(param: LoadGreenhouseParams): Result<GreenhouseSnapshot> =
                if (param.scenario == GreenhouseScenario.CONNECTION_ERROR) Result.failure(IllegalStateException("test connection failure"))
                else Result.success(payload)
        }
        val container = GreenhouseDependenciesContainer(
            object : GreenhouseUseCases {
                override val load = loader
                override val locate = object : UseCase<Boolean, WeatherLocation?> {
                    override suspend fun execute(param: Boolean) = error("Permission UI is disabled in this isolated fixture")
                }
            },
            GreenhouseUiMapperImpl(), GreenhouseResources(),
        )
        setContent {
            KoinApplication(application = { modules(greenhouseUiFlowModule) }) {
                MaterialTheme { GreenhouseEntryPoint(container, this@GreenhouseScreenSmokeActivity, requestLocation = false) }
            }
        }
    }

    fun featureViewModel(): GreenhouseViewModel = ViewModelProvider(this)[GreenhouseViewModel::class.java]

    /** Read on Main without ComposeTestRule/Espresso or global root callbacks. */
    fun semanticNodes(): List<SemanticsNode> {
        val nodes = mutableListOf<SemanticsNode>()
        fun visit(view: View) {
            if (view is ViewRootForTest) {
                nodes += view.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
        }
        visit(window.decorView)
        return nodes
    }
}
