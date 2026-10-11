package link.agroculturescare.history.flow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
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
import link.agroculturescare.history.flow.di.historyUiFlowModule
import link.agroculturescare.history.model.*
import org.koin.core.error.InstanceCreationException
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.*
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
internal class HistoryKoinModuleTest {
    private val useCases = object : HistoryUseCases {
        override val load: UseCase<ObservationQuery, List<Observation>> get() = error("Container resolution must not execute lazy load")
        override val save: UseCase<SaveObservationParams, Observation> get() = error("Container resolution must not save")
        override val delete: UseCase<String, Unit> get() = error("Container resolution must not delete")
        override val thumbnail: UseCase<String, ByteArray?> get() = error("Container resolution must not load thumbnails")
    }

    @Test
    fun `when container and saved handle are supplied then real ViewModel binding restores filters and store retains instance`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = SavedStateHandle(mapOf("history.period" to "TODAY", "history.result" to "DISEASE_CANDIDATE"))
        val queries = mutableListOf<ObservationQuery>()
        val navigated = mutableListOf<String>()
        val observation = Observation("13572468-bdf0-4ace-8fed-0123456789ab", Instant.parse("2026-10-09T12:34:00Z"),
            ObservationResult.DISEASE_CANDIDATE, 0.8125f, "container-model", "mosaic", "Доменная мозаика")
        val mapped = persistentListOf(HistoryObservationUiModel(observation.id, observation.result,
            "container-mapped-time", "display-only-disease", 81, "container-mapped-model"))
        val containerCases = object : HistoryUseCases {
            override val load = object : UseCase<ObservationQuery, List<Observation>> {
                override suspend fun execute(param: ObservationQuery): Result<List<Observation>> {
                    queries += param
                    return Result.success(listOf(observation))
                }
            }
            override val save: UseCase<SaveObservationParams, Observation> get() = error("Unexpected save")
            override val delete: UseCase<String, Unit> get() = error("Unexpected delete")
            override val thumbnail: UseCase<String, ByteArray?> get() = error("Unexpected thumbnail")
        }
        val mapperInputs = mutableListOf<List<Observation>>()
        val mapper = object : HistoryUiMapper {
            override fun map(observations: List<Observation>) = mapped.also { mapperInputs += observations }
        }
        val container = HistoryDependenciesContainer(containerCases, mapper, HistoryResources(), HistoryExternalNavigator(navigated::add))
        // Mirror greenhouse's host binding test: the container must supply its exact aggregate
        // and mapper; the SavedStateHandle is supplied by the owner-facing Koin resolution seam.
        val app = koinApplication { modules(historyUiFlowModule, module { single { saved } }) }
        val store = ViewModelStore()
        try {
            val factory = viewModelFactory { initializer { app.koin.get<HistoryViewModel> { parametersOf(container) } } }
            val vm = ViewModelProvider(store, factory)[HistoryViewModel::class.java]
            val state = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.state.first { !it.isLoading } } }
            assertEquals(HistoryViewState(period = ObservationPeriod.TODAY, result = ObservationResult.DISEASE_CANDIDATE, observations = mapped, hasLoaded = true), state)
            assertEquals(listOf(ObservationQuery(ObservationPeriod.TODAY, ObservationResult.DISEASE_CANDIDATE)), queries)
            assertEquals(listOf(listOf(observation)), mapperInputs)
            assertSame(vm, ViewModelProvider(store, factory)[HistoryViewModel::class.java])
            vm.onUIEvent(HistoryUIEvent.OnRecommendations(observation.id))
            assertEquals(listOf("Доменная мозаика"), navigated)
            vm.onUIEvent(HistoryUIEvent.OnResultSelected(null))
            assertNull(saved.get<String>("history.result"))
            withContext(Dispatchers.Default) { withTimeout(5_000) { vm.state.first { !it.isLoading } } }
            assertEquals(listOf(ObservationQuery(ObservationPeriod.TODAY, ObservationResult.DISEASE_CANDIDATE),
                ObservationQuery(ObservationPeriod.TODAY, null)), queries)
        } finally { store.clear(); runCurrent(); app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun `when navigator parameter is supplied then real module wires exact aggregate mapper resources and navigator`() {
        val destinations = mutableListOf<String>()
        val navigator = HistoryExternalNavigator(destinations::add)
        val app = koinApplication { modules(historyUiFlowModule, module { single<HistoryUseCases> { useCases } }) }
        try {
            val first = app.koin.get<HistoryDependenciesContainer> { parametersOf(navigator) }
            val second = app.koin.get<HistoryDependenciesContainer> { parametersOf(navigator) }
            assertSame(useCases, first.useCases)
            assertSame(navigator, first.navigator)
            assertIs<HistoryUiMapperImpl>(first.mapper)
            assertIs<HistoryResources>(first.resources)
            assertNotSame(first, second)
            assertNotSame(first.mapper, second.mapper)
            assertNotSame(first.resources, second.resources)
            first.navigator.diagnose("Мозаика из контейнера")
            assertEquals(listOf("Мозаика из контейнера"), destinations)
        } finally { app.close() }
    }

    @Test
    fun `when navigator parameter is omitted then container binding fails rather than inventing navigation`() {
        val app = koinApplication { modules(historyUiFlowModule, module { single<HistoryUseCases> { useCases } }) }
        try { assertFailsWith<InstanceCreationException> { app.koin.get<HistoryDependenciesContainer>() } }
        finally { app.close() }
    }

    @Test
    fun `when container parameter is omitted then real ViewModel binding rejects missing dependencies`() {
        val app = koinApplication { modules(historyUiFlowModule) }
        try { assertFailsWith<InstanceCreationException> { app.koin.get<HistoryViewModel>() } }
        finally { app.close() }
    }
}
