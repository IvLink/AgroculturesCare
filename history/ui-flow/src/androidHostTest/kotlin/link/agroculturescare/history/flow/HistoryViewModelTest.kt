package link.agroculturescare.history.flow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.history.model.*
import kotlin.test.*
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
internal class HistoryViewModelTest {
    @Test
    fun `when initialized then exact default query loads once with loading and mapped state`() = withViewModel {
        assertEquals(HistoryViewState(isLoading = true), vm.state.value)
        val load = awaitLoad()
        assertEquals(ObservationQuery(), load.param)
        load.reply.complete(Result.success(records))
        assertEquals(HistoryViewState(observations = ui(records), hasLoaded = true), awaitIdle())
        assertEquals(listOf(ObservationQuery()), loads)
        assertEquals(listOf(records), mapper.inputs)
        assertEquals(emptyList(), navigated)
        assertEquals(emptyList(), deletes)
    }

    @Test
    fun `when saved filters exist then both selections control the initial query`() = withViewModel(
        mapOf("history.period" to "TODAY", "history.result" to "DISEASE_CANDIDATE"),
    ) {
        assertEquals(HistoryViewState(isLoading = true, period = ObservationPeriod.TODAY, result = ObservationResult.DISEASE_CANDIDATE), vm.state.value)
        val load = awaitLoad()
        assertEquals(ObservationQuery(ObservationPeriod.TODAY, ObservationResult.DISEASE_CANDIDATE, 200), load.param)
        load.reply.complete(Result.success(records))
        assertEquals(HistoryViewState(period = ObservationPeriod.TODAY, result = ObservationResult.DISEASE_CANDIDATE, observations = ui(records), hasLoaded = true), awaitIdle())
    }

    @Test
    fun `when saved enum names are unknown then safe defaults load`() = withViewModel(
        mapOf("history.period" to "REMOVED_PERIOD", "history.result" to "REMOVED_RESULT"),
    ) {
        finishInitial()
        assertEquals(listOf(ObservationQuery()), loads)
        assertEquals(HistoryViewState(observations = ui(records), hasLoaded = true), vm.state.value)
    }

    @Test
    fun `when filters change then old rows clear exact combined queries load and selections are saved`() = withViewModel {
        finishInitial()
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(records.first().id))
        vm.onUIEvent(HistoryUIEvent.OnPeriodSelected(ObservationPeriod.LAST_SEVEN_DAYS))
        assertEquals(HistoryViewState(isLoading = true, period = ObservationPeriod.LAST_SEVEN_DAYS), vm.state.value)
        assertEquals("LAST_SEVEN_DAYS", saved.get<String>("history.period"))
        val periodLoad = awaitLoad()
        assertEquals(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS), periodLoad.param)
        periodLoad.reply.complete(Result.success(records))
        awaitIdle()

        vm.onUIEvent(HistoryUIEvent.OnResultSelected(ObservationResult.UNCERTAIN))
        assertEquals(HistoryViewState(isLoading = true, period = ObservationPeriod.LAST_SEVEN_DAYS, result = ObservationResult.UNCERTAIN), vm.state.value)
        assertEquals("UNCERTAIN", saved.get<String>("history.result"))
        val resultLoad = awaitLoad()
        assertEquals(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS, ObservationResult.UNCERTAIN), resultLoad.param)
        resultLoad.reply.complete(Result.success(emptyList()))
        assertEquals(HistoryViewState(period = ObservationPeriod.LAST_SEVEN_DAYS, result = ObservationResult.UNCERTAIN, hasLoaded = true), awaitIdle())

        vm.onUIEvent(HistoryUIEvent.OnResultSelected(null))
        assertNull(saved.get<String>("history.result"))
        val allResults = awaitLoad()
        assertEquals(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS, null), allResults.param)
        allResults.reply.complete(Result.success(records))
        assertEquals(HistoryViewState(period = ObservationPeriod.LAST_SEVEN_DAYS, observations = ui(records), hasLoaded = true), awaitIdle())
        assertEquals(listOf(ObservationQuery(), periodLoad.param, resultLoad.param, allResults.param), loads)
    }

    @Test
    fun `when refresh or identical filters are selected during loading then active request is not restarted`() = withViewModel {
        vm
        val load = awaitLoad()
        vm.onUIEvent(HistoryUIEvent.OnRefresh)
        vm.onRefresh()
        vm.onUIEvent(HistoryUIEvent.OnPeriodSelected(ObservationPeriod.ALL))
        vm.onUIEvent(HistoryUIEvent.OnResultSelected(null))
        runCurrent()
        assertTrue(load.job.isActive)
        assertEquals(listOf(ObservationQuery()), loads)
        load.reply.complete(Result.success(records))
        awaitIdle()
        vm.onUIEvent(HistoryUIEvent.OnPeriodSelected(ObservationPeriod.ALL))
        vm.onUIEvent(HistoryUIEvent.OnResultSelected(null))
        runCurrent()
        assertEquals(listOf(ObservationQuery()), loads)
    }

    @Test
    fun `when refresh fails then cached rows remain and retry clears error before replacing rows`() = withViewModel {
        finishInitial()
        vm.onUIEvent(HistoryUIEvent.OnRefresh)
        assertEquals(HistoryViewState(isLoading = true, observations = ui(records), hasLoaded = true), vm.state.value)
        awaitLoad().reply.complete(Result.failure(IllegalStateException("load-result-failure")))
        assertEquals(HistoryViewState(observations = ui(records), uiError = HistoryUIError.LOAD_FAILED, hasLoaded = true), awaitIdle())
        vm.onUIEvent(HistoryUIEvent.OnRefresh)
        assertEquals(HistoryViewState(isLoading = true, observations = ui(records), hasLoaded = true), vm.state.value)
        val replacement = listOf(record(9, ObservationResult.HEALTHY))
        awaitLoad().reply.complete(Result.success(replacement))
        assertEquals(HistoryViewState(observations = ui(replacement), hasLoaded = true), awaitIdle())
        assertEquals(List(3) { ObservationQuery() }, loads)
        assertEquals(listOf(records, replacement), mapper.inputs)
    }

    @Test
    fun `when lazy loader resolution throws then loading ends with LOAD_FAILED without executing`() = withViewModel {
        loadResolutionFailure = IllegalStateException("lazy-loader-failure")
        vm
        assertEquals(HistoryViewState(blockingError = HistoryUIError.LOAD_FAILED), awaitIdle())
        assertEquals(emptyList(), loads)
        assertEquals(emptyList(), mapper.inputs)
    }

    @Test
    fun `when loader execute throws then LOAD_FAILED is shown and retry can recover`() = withViewModel {
        loadExecuteFailure = IllegalArgumentException("loader-execute-failure")
        vm
        assertEquals(HistoryViewState(blockingError = HistoryUIError.LOAD_FAILED), awaitIdle())
        assertEquals(listOf(ObservationQuery()), loads)
        loadExecuteFailure = null
        vm.onRefresh()
        awaitLoad().reply.complete(Result.success(records))
        assertEquals(HistoryViewState(observations = ui(records), hasLoaded = true), awaitIdle())
    }

    @Test
    fun `when cancelled loader returns late success then newer filtered rows and domain navigation survive`() = withViewModel {
        val old = startCancelledLoad()
        val latest = listOf(record(8, diseaseName = "Мозаика из нового запроса"))
        awaitLoad().reply.complete(Result.success(latest))
        val expected = HistoryViewState(period = ObservationPeriod.TODAY, observations = ui(latest), hasLoaded = true)
        assertEquals(expected, awaitIdle())
        old.reply.complete(Result.success(records))
        awaitFinished(old)
        assertEquals(expected, vm.state.value)
        assertEquals(listOf(emptyList(), latest), mapper.inputs)
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(latest.single().id))
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(records.first().id))
        assertEquals(listOf("Мозаика из нового запроса"), navigated)
    }

    @Test
    fun `when cancelled loader returns late failure then newer successful state has no error`() = withViewModel {
        val old = startCancelledLoad()
        awaitLoad().reply.complete(Result.success(records))
        val expected = awaitIdle()
        old.reply.complete(Result.failure(IllegalStateException("late-result-error")))
        awaitFinished(old)
        assertEquals(expected, vm.state.value)
        assertNull(vm.state.value.uiError)
    }

    @Test
    fun `when cancelled loader throws late then catch branch cannot overwrite newer state`() = withViewModel {
        val old = startCancelledLoad()
        old.throwReply = true
        awaitLoad().reply.complete(Result.success(records))
        val expected = awaitIdle()
        old.reply.complete(Result.failure(IllegalStateException("late-thrown-error")))
        awaitFinished(old)
        assertEquals(expected, vm.state.value)
        assertNull(vm.state.value.uiError)
    }

    @Test
    fun `when result changes during loading then old request is cancelled and late rows cannot leak into new filter`() = withViewModel(
        mapOf("history.period" to "LAST_SEVEN_DAYS"),
    ) {
        swallowLoadCancellation = true
        vm
        val old = awaitLoad()
        vm.onUIEvent(HistoryUIEvent.OnResultSelected(ObservationResult.HEALTHY))
        assertTrue(old.job.isCancelled)
        assertEquals("HEALTHY", saved.get<String>("history.result"))
        val current = awaitLoad()
        assertEquals(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS, ObservationResult.HEALTHY), current.param)
        val healthy = listOf(record(19, ObservationResult.HEALTHY, null))
        current.reply.complete(Result.success(healthy))
        val expected = HistoryViewState(period = ObservationPeriod.LAST_SEVEN_DAYS, result = ObservationResult.HEALTHY, observations = ui(healthy), hasLoaded = true)
        assertEquals(expected, awaitIdle())
        old.reply.complete(Result.success(records))
        awaitFinished(old)
        assertEquals(expected, vm.state.value)
        assertEquals(listOf(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS), current.param), loads)
    }

    @Test
    fun `when changed filter fails then old rows are not displayed under the new selection`() = withViewModel {
        finishInitial()
        vm.onUIEvent(HistoryUIEvent.OnResultSelected(ObservationResult.INPUT_REJECTED))
        val request = awaitLoad()
        assertEquals(ObservationQuery(ObservationPeriod.ALL, ObservationResult.INPUT_REJECTED), request.param)
        request.reply.complete(Result.failure(IllegalStateException("new-filter-failed")))
        assertEquals(HistoryViewState(result = ObservationResult.INPUT_REJECTED, blockingError = HistoryUIError.LOAD_FAILED), awaitIdle())
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(records.first().id))
        assertEquals(emptyList(), navigated)
    }

    @Test
    fun `when recommendations are requested then only visible domain candidates navigate with domain disease name`() = withViewModel {
        val candidate = record(11, diseaseName = "Доменный фитофтороз")
        val noDisease = record(12, diseaseName = null)
        val hidden = record(13)
        mapper.hiddenIds = setOf(hidden.id)
        val otherResults = listOf(ObservationResult.HEALTHY, ObservationResult.UNCERTAIN, ObservationResult.INPUT_REJECTED)
            .mapIndexed { index, result -> record(14 + index, result, "misleading noncandidate label") }
        finishInitial(listOf(candidate, noDisease, hidden) + otherResults)
        (listOf(noDisease.id, hidden.id, "unknown-id") + otherResults.map { it.id }).forEach {
            vm.onUIEvent(HistoryUIEvent.OnRecommendations(it))
        }
        assertEquals(emptyList(), navigated)
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(candidate.id))
        assertEquals(listOf("Доменный фитофтороз"), navigated)
        assertNotEquals(candidate.diseaseName, vm.state.value.observations.first().diseaseName)
    }

    @Test
    fun `when refresh is loading cached candidates then recommendations cannot navigate`() = withViewModel {
        finishInitial()
        vm.onRefresh()
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(records.first().id))
        assertEquals(emptyList(), navigated)
        awaitLoad().reply.complete(Result.success(records))
        awaitIdle()
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(records.first().id))
        assertEquals(listOf(records.first().diseaseName), navigated)
    }

    @Test
    fun `when deletion is not confirmed or is cancelled then no delete runs`() = withViewModel {
        finishInitial()
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete("unknown-id"))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        assertNull(vm.state.value.deleteConfirmation)
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(records.first().id))
        assertEquals(ui(records).first(), vm.state.value.deleteConfirmation)
        assertEquals(emptyList(), deletes)
        vm.onUIEvent(HistoryUIEvent.OnCancelDelete)
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        runCurrent()
        assertNull(vm.state.value.deleteConfirmation)
        assertNull(vm.state.value.deletingId)
        assertEquals(emptyList(), deletes)
        assertEquals(listOf(ObservationQuery()), loads)
    }

    @Test
    fun `when deletion is in flight then duplicate confirms and requests are ignored and deleted candidate cannot navigate`() = withViewModel {
        finishInitial()
        val id = records.first().id
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        assertEquals(HistoryViewState(observations = ui(records), deletingId = id, hasLoaded = true), vm.state.value)
        val deletion = awaitDelete()
        assertEquals(id, deletion.param)
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(records.last().id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(id))
        runCurrent()
        assertEquals(listOf(id), deletes)
        assertEquals(emptyList(), navigated)
        assertNull(vm.state.value.deleteConfirmation)
        deletion.reply.complete(Result.success(Unit))
        val reload = awaitLoad()
        assertEquals(ObservationQuery(), reload.param)
        assertEquals(HistoryViewState(isLoading = true, observations = ui(records), hasLoaded = true), vm.state.value)
        reload.reply.complete(Result.success(records.drop(1)))
        assertEquals(HistoryViewState(observations = ui(records.drop(1)), hasLoaded = true), awaitIdle())
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(id))
        assertEquals(emptyList(), navigated)
    }

    @Test
    fun `when any observation is being deleted then other visible candidates cannot navigate either`() = withViewModel {
        finishInitial()
        val deleting = records.first()
        val otherCandidate = records.last()
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(deleting.id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        assertEquals(deleting.id, awaitDelete().param)
        vm.onUIEvent(HistoryUIEvent.OnRecommendations(otherCandidate.id))
        assertEquals(emptyList(), navigated, "Recommendations are disabled throughout an in-flight deletion")
        assertEquals(deleting.id, vm.state.value.deletingId)
        assertEquals(listOf(deleting.id), deletes)
    }

    @Test
    fun `when filters change during deletion then success reloads current filters rather than original ones`() = withViewModel(
        mapOf("history.period" to "TODAY", "history.result" to "DISEASE_CANDIDATE"),
    ) {
        finishInitial()
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(records.first().id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        val deletion = awaitDelete()
        vm.onUIEvent(HistoryUIEvent.OnPeriodSelected(ObservationPeriod.LAST_SEVEN_DAYS))
        val filterLoad = awaitLoad()
        filterLoad.reply.complete(Result.success(records))
        awaitIdle()
        deletion.reply.complete(Result.success(Unit))
        val reload = awaitLoad()
        assertEquals(ObservationQuery(ObservationPeriod.LAST_SEVEN_DAYS, ObservationResult.DISEASE_CANDIDATE), reload.param)
        reload.reply.complete(Result.success(records.drop(1)))
        assertEquals(HistoryViewState(period = ObservationPeriod.LAST_SEVEN_DAYS, result = ObservationResult.DISEASE_CANDIDATE,
            observations = ui(records.drop(1)), hasLoaded = true), awaitIdle())
        assertEquals(listOf(ObservationQuery(ObservationPeriod.TODAY, ObservationResult.DISEASE_CANDIDATE), filterLoad.param, reload.param), loads)
    }

    @Test
    fun `when deletion returns failure then rows remain marker clears and retry clears DELETE_FAILED`() = withViewModel {
        finishInitial()
        val id = records.first().id
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        awaitDelete().reply.complete(Result.failure(IllegalStateException("delete-result-error")))
        assertEquals(HistoryViewState(observations = ui(records), uiError = HistoryUIError.DELETE_FAILED, hasLoaded = true), awaitDeleteIdle())
        assertEquals(listOf(ObservationQuery()), loads)
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        assertEquals(HistoryViewState(observations = ui(records), deletingId = id, hasLoaded = true), vm.state.value)
        awaitDelete().reply.complete(Result.success(Unit))
        awaitLoad().reply.complete(Result.success(records.drop(1)))
        assertEquals(HistoryViewState(observations = ui(records.drop(1)), hasLoaded = true), awaitIdle())
        assertEquals(listOf(id, id), deletes)
    }

    @Test
    fun `when lazy delete resolution throws then DELETE_FAILED is shown without executing or reloading`() = withViewModel {
        finishInitial()
        deleteResolutionFailure = IllegalStateException("lazy-delete-failure")
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(records.first().id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        assertEquals(HistoryViewState(observations = ui(records), uiError = HistoryUIError.DELETE_FAILED, hasLoaded = true), awaitDeleteIdle())
        assertEquals(emptyList(), deletes)
        assertEquals(listOf(ObservationQuery()), loads)
    }

    @Test
    fun `when delete execute throws then DELETE_FAILED is shown and exact requested ID is recorded`() = withViewModel {
        finishInitial()
        deleteExecuteFailure = IllegalStateException("delete-execute-failure")
        vm.onUIEvent(HistoryUIEvent.OnRequestDelete(records.first().id))
        vm.onUIEvent(HistoryUIEvent.OnConfirmDelete)
        assertEquals(HistoryViewState(observations = ui(records), uiError = HistoryUIError.DELETE_FAILED, hasLoaded = true), awaitDeleteIdle())
        assertEquals(listOf(records.first().id), deletes)
        assertEquals(listOf(ObservationQuery()), loads)
    }

    @Test
    fun `when initial load returns unknown failure then it is blocking and not a successful empty list`() = withViewModel {
        vm
        awaitLoad().reply.complete(Result.failure(IllegalStateException("initial database failure")))
        assertEquals(HistoryViewState(blockingError = HistoryUIError.LOAD_FAILED), awaitIdle())
        assertEquals(emptyList(), mapper.inputs)
        vm.onRefresh()
        assertEquals(HistoryViewState(isLoading = true), vm.state.value)
        awaitLoad().reply.complete(Result.success(records))
        assertEquals(HistoryViewState(observations = ui(records), hasLoaded = true), awaitIdle())
        assertEquals(List(2) { ObservationQuery() }, loads)
    }

    @Test
    fun `when successful empty history refresh fails then empty payload stays valid with inline warning`() = withViewModel {
        finishInitial(emptyList())
        assertEquals(HistoryViewState(hasLoaded = true), vm.state.value)
        vm.onRefresh()
        assertEquals(HistoryViewState(isLoading = true, hasLoaded = true), vm.state.value)
        awaitLoad().reply.complete(Result.failure(BusinessException.BlockingException(null, message = "refresh database failure")))
        assertEquals(HistoryViewState(uiError = HistoryUIError.LOAD_FAILED, hasLoaded = true), awaitIdle())
        assertEquals(listOf<List<Observation>>(emptyList()), mapper.inputs)
        vm.onRefresh()
        awaitLoad().reply.complete(Result.success(emptyList()))
        assertEquals(HistoryViewState(hasLoaded = true), awaitIdle())
        assertEquals(List(3) { ObservationQuery() }, loads)
    }

    @Test
    fun `when initial load returns known warning then severity stays warning without marking loaded`() = withViewModel {
        vm
        awaitLoad().reply.complete(Result.failure(BusinessException.WarningException(null, message = "known warning")))
        assertEquals(HistoryViewState(uiError = HistoryUIError.LOAD_FAILED), awaitIdle())
        assertEquals(emptyList(), mapper.inputs)
    }

    private fun withViewModel(savedValues: Map<String, Any?> = emptyMap(), block: suspend Fixture.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture(this, savedValues)
        try { fixture.block() }
        finally { fixture.store.clear(); fixture.releaseReplies(); runCurrent(); Dispatchers.resetMain() }
    }

    private class Fixture(private val scope: TestScope, savedValues: Map<String, Any?>) {
        val saved = SavedStateHandle(savedValues)
        val store = ViewModelStore()
        val records = listOf(record(1), record(2, diseaseName = "Мозаика"))
        val mapper = RecordingMapper()
        val navigated = mutableListOf<String>()
        val loads = mutableListOf<ObservationQuery>()
        val deletes = mutableListOf<String>()
        private val pendingLoads = Channel<Pending<ObservationQuery, List<Observation>>>(Channel.UNLIMITED)
        private val pendingDeletes = Channel<Pending<String, Unit>>(Channel.UNLIMITED)
        private val replies = mutableListOf<CompletableDeferred<*>>()
        var loadResolutionFailure: Throwable? = null
        var loadExecuteFailure: Throwable? = null
        var deleteResolutionFailure: Throwable? = null
        var deleteExecuteFailure: Throwable? = null
        var swallowLoadCancellation = false
        private val loader = object : UseCase<ObservationQuery, List<Observation>> {
            override suspend fun execute(param: ObservationQuery): Result<List<Observation>> {
                loads += param
                loadExecuteFailure?.let { throw it }
                val request = Pending<ObservationQuery, List<Observation>>(param, currentCoroutineContext()[Job]!!)
                replies += request.reply
                pendingLoads.send(request)
                val swallow = swallowLoadCancellation
                val result = try { request.reply.await() } catch (cancelled: CancellationException) {
                    if (!swallow) throw cancelled
                    withContext(NonCancellable) { request.reply.await() }
                }
                if (request.throwReply) result.getOrThrow()
                return result
            }
        }
        private val deletion = object : UseCase<String, Unit> {
            override suspend fun execute(param: String): Result<Unit> {
                deletes += param
                deleteExecuteFailure?.let { throw it }
                val request = Pending<String, Unit>(param, currentCoroutineContext()[Job]!!)
                replies += request.reply
                pendingDeletes.send(request)
                return request.reply.await()
            }
        }
        private val useCases = object : HistoryUseCases {
            override val load: UseCase<ObservationQuery, List<Observation>> get() { loadResolutionFailure?.let { throw it }; return loader }
            override val delete: UseCase<String, Unit> get() { deleteResolutionFailure?.let { throw it }; return deletion }
            override val save: UseCase<SaveObservationParams, Observation> get() = error("History UI must not save observations")
            override val thumbnail: UseCase<String, ByteArray?> get() = error("ViewModel must not load image pixels")
        }
        val vm by lazy { HistoryViewModel(useCases, mapper, HistoryExternalNavigator(navigated::add), saved).also { store.put("history-test", it) } }
        suspend fun awaitLoad() = realAwait { pendingLoads.receive() }
        suspend fun awaitDelete() = realAwait { pendingDeletes.receive() }
        suspend fun awaitIdle() = realAwait { vm.state.first { !it.isLoading } }
        suspend fun awaitDeleteIdle() = realAwait { vm.state.first { it.deletingId == null && it.uiError == HistoryUIError.DELETE_FAILED } }
        suspend fun awaitFinished(request: Pending<*, *>) { realAwait { request.job.join() }; runCurrent() }
        suspend fun finishInitial(rows: List<Observation> = records) { vm; awaitLoad().reply.complete(Result.success(rows)); awaitIdle() }
        suspend fun startCancelledLoad(): Pending<ObservationQuery, List<Observation>> {
            swallowLoadCancellation = true
            vm
            val old = awaitLoad()
            vm.onUIEvent(HistoryUIEvent.OnPeriodSelected(ObservationPeriod.TODAY))
            assertTrue(old.job.isCancelled)
            return old
        }
        fun runCurrent() = scope.runCurrent()
        fun releaseReplies() { replies.forEach { it.cancel() } }
    }

    private class Pending<P, R>(val param: P, val job: Job) {
        val reply = CompletableDeferred<Result<R>>()
        var throwReply = false
    }

    private class RecordingMapper : HistoryUiMapper {
        val inputs = mutableListOf<List<Observation>>()
        var hiddenIds = emptySet<String>()
        override fun map(observations: List<Observation>) = observations.filterNot { it.id in hiddenIds }.map(::uiItem).toImmutableList()
            .also { inputs += observations.toList() }
    }

    private companion object {
        // Like greenhouse tests, wait on Default with a real timeout while runTest drives Main.
        suspend fun <T> realAwait(block: suspend () -> T): T = withContext(Dispatchers.Default) { withTimeout(5_000) { block() } }
        fun record(index: Int, result: ObservationResult = ObservationResult.DISEASE_CANDIDATE, diseaseName: String? = "Фитофтороз $index") = Observation(
            "10203040-5060-4780-90ab-${index.toString().padStart(12, '0')}", Instant.parse("2026-10-09T12:34:00Z"),
            result, 0.875f, "domain-model-$index", "disease-id-$index", diseaseName,
        )
        fun uiItem(observation: Observation) = HistoryObservationUiModel(observation.id, observation.result,
            "mapped:${observation.id}", "UI:${observation.diseaseName}", 41, "ui:${observation.modelId}")
        fun ui(records: List<Observation>) = records.map(::uiItem).toImmutableList()
    }
}
