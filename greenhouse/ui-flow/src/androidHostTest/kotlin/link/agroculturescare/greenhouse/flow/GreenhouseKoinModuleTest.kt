package link.agroculturescare.greenhouse.flow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.error.ErrorKeys
import link.agroculturescare.greenhouse.flow.di.greenhouseUiFlowModule
import link.agroculturescare.greenhouse.model.*
import org.koin.core.error.InstanceCreationException
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class GreenhouseKoinModuleTest {
    @Test
    fun `when API configuration selects simulator then actual container and pending or failed initial state never fall back to demo`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            listOf(SiteApiConfig() to MeasurementOrigin.DEMO,
                SiteApiConfig("http://site.test:8080", "zone-1") to MeasurementOrigin.SIMULATOR).forEach { (config, origin) ->
                val started = CompletableDeferred<Unit>()
                val reply = CompletableDeferred<Result<GreenhouseSnapshot>>()
                val requests = mutableListOf<GreenhouseScenario>()
                val useCases = object : GreenhouseUseCases {
                    override val locate: UseCase<Boolean, WeatherLocation?> get() = error("No location request in this test")
                    override val load = object : UseCase<LoadGreenhouseParams, GreenhouseSnapshot> {
                        override suspend fun execute(param: LoadGreenhouseParams): Result<GreenhouseSnapshot> {
                            requests += param.scenario
                            started.complete(Unit)
                            return reply.await()
                        }
                    }
                }
                val app = koinApplication { modules(greenhouseUiFlowModule, module {
                    single { config }
                    single<GreenhouseUseCases> { useCases }
                    single { SavedStateHandle() }
                }) }
                val store = ViewModelStore()
                try {
                    val container = app.koin.get<GreenhouseDependenciesContainer>()
                    assertEquals(origin, container.measurementOrigin)
                    assertSame(useCases, container.useCases)
                    val vm = app.koin.get<GreenhouseViewModel> { parametersOf(container) }.also { store.put("origin-test", it) }
                    assertEquals(GreenhouseViewState(isLoading = true, measurementOrigin = origin), vm.state.value)
                    withContext(Dispatchers.Default) { withTimeout(5_000) { started.await() } }
                    reply.complete(Result.failure(BusinessException.BlockingException(null, key = ErrorKeys.CONNECTION)))
                    val failed = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.state.first { !it.isLoading } } }
                    assertEquals(GreenhouseViewState(blockingError = GreenhouseUIError.CONNECTION_FAILED, measurementOrigin = origin), failed)
                    assertEquals(listOf(GreenhouseScenario.NORMAL), requests)
                } finally { store.clear(); reply.cancel(); runCurrent(); app.close() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun `when container is passed to real Koin binding then saved selections load and provider store retains instance`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = SavedStateHandle(mapOf("greenhouse.scenario" to "STALE", "greenhouse.metric" to "SOIL_MOISTURE"))
        val requests = mutableListOf<GreenhouseScenario>()
        val useCases = object : GreenhouseUseCases {
            override val locate = object : UseCase<Boolean, WeatherLocation?> {
                override suspend fun execute(param: Boolean) = error("Location was not requested by this fixture")
            }
            override val load = object : UseCase<LoadGreenhouseParams, GreenhouseSnapshot> {
                override suspend fun execute(param: LoadGreenhouseParams): Result<GreenhouseSnapshot> {
                    requests += param.scenario
                    return Result.success(GreenhouseSnapshot(emptyList(), emptyList(), null, weatherFailure = WeatherFailure.NOT_CONFIGURED))
                }
            }
        }
        // No global aggregate/mapper bindings: parameters must select this exact container.
        val container = GreenhouseDependenciesContainer(useCases, GreenhouseUiMapperImpl(), GreenhouseResources())
        val app = koinApplication { modules(greenhouseUiFlowModule, module { single { saved } }) }
        val store = ViewModelStore()
        try {
            val factory = viewModelFactory { initializer { app.koin.get<GreenhouseViewModel> { parametersOf(container) } } }
            val vm = ViewModelProvider(store, factory)[GreenhouseViewModel::class.java]
            val state = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.state.first { !it.isLoading } } }
            assertEquals(GreenhouseScenario.STALE, state.scenario)
            assertEquals(GreenhouseMetric.SOIL_MOISTURE, state.selectedMetric)
            assertEquals(WeatherFailure.NOT_CONFIGURED, state.data!!.weatherFailure)
            assertEquals(listOf(GreenhouseScenario.STALE), requests)
            assertSame(vm, ViewModelProvider(store, factory)[GreenhouseViewModel::class.java])
            vm.onUIEvent(GreenhouseUIEvent.OnMetricSelected(GreenhouseMetric.AIR_HUMIDITY))
            assertEquals("AIR_HUMIDITY", saved.get<String>("greenhouse.metric"))
        } finally { store.clear(); runCurrent(); app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun `when greenhouse container parameter is omitted then real binding fails instead of constructing wrong dependencies`() {
        val app = koinApplication { modules(greenhouseUiFlowModule) }
        try { assertFailsWith<InstanceCreationException> { app.koin.get<GreenhouseViewModel>() } }
        finally { app.close() }
    }
}
