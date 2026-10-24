package link.agroculturescare.diagnosis.flow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
import link.agroculturescare.*
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.diagnosis.model.BuildProductSearchParams
import link.agroculturescare.diagnosis.model.DiagnosisUseCases
import link.agroculturescare.dose.model.CalculateDoseParams
import link.agroculturescare.dose.model.DoseCalculation
import link.agroculturescare.error.UIError
import link.agroculturescare.rag.model.AskKnowledgeParams
import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.web.model.SearchWebParams
import link.agroculturescare.web.model.WebSearchResult
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class DiagnosisViewModelTest {
    @Test
    fun `when preparation getter throws then blocking error allows mandatory retry without any diagnosis work`() = withViewModel {
        prepareResolutionFailure = IllegalStateException("embedder unavailable")
        vm
        val failed = awaitState { it.uiError != null && it.busy == null }
        assertEquals(UIError.Blocking("embedder unavailable"), failed.uiError)
        assertNull(failed.busy)
        assertTrue(failed.canRetryError)
        assertEquals(emptyList(), preparation.inputs)
        vm.onUIEvent(DiagnosisUIEvent.OnDiagnose("not prepared"))
        runCurrent()
        assertEquals(emptyList(), diagnosisInputs)
        assertEquals(emptyList(), asking.inputs)
        prepareResolutionFailure = null
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        val retry = preparation.next()
        assertEquals(DiagnosisUiState(), vm.state.value)
        retry.reply.complete(Result.success(true))
        assertEquals(DiagnosisUiState(busy = null), awaitState { it.busy == null && it.uiError == null })
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when preparation returns business warning then blocking error preserves metadata and retry prepares`() = withViewModel {
        vm
        val initial = preparation.next()
        initial.reply.complete(Result.failure(BusinessException.WarningException(null, "prep-id", "prep-key", "index failed")))
        val failed = awaitState { it.uiError != null && it.busy == null }
        assertEquals(UIError.Blocking("index failed", "prep-id", "prep-key"), failed.uiError)
        assertTrue(failed.canRetryError)
        awaitFinished(initial)
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        preparation.next().reply.complete(Result.success(true))
        assertEquals(DiagnosisUiState(busy = null), awaitState { it.busy == null && it.uiError == null })
        assertEquals(listOf(Unit, Unit), preparation.inputs)
    }

    @Test
    fun `when preparation execution throws then loading becomes retryable blocker`() = withViewModel {
        preparation.executeFailure = IllegalArgumentException("prepare threw")
        vm
        val failed = awaitState { it.uiError != null && it.busy == null }
        assertEquals(UIError.Blocking("prepare threw"), failed.uiError)
        assertNull(failed.busy)
        assertTrue(failed.canRetryError)
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when preparation is active then diagnose and retry are ignored without resolving answer`() = withViewModel {
        vm
        val pending = preparation.next()
        vm.onUIEvent(DiagnosisUIEvent.OnDiagnose("premature disease"))
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        runCurrent()
        assertEquals(DiagnosisUiState(), vm.state.value)
        assertEquals(emptyList(), diagnosisInputs)
        assertEquals(emptyList(), asking.inputs)
        assertEquals(listOf(Unit), preparation.inputs)
        pending.reply.complete(Result.success(true))
        awaitState { it.busy == null }
    }

    @Test
    fun `when diagnosis getter throws then warning retains disease and retry repeats exact diagnosis action`() = withViewModel {
        finishPreparation()
        diagnosisResolutionFailure = IllegalStateException("query builder missing")
        vm.onUIEvent(DiagnosisUIEvent.OnDiagnose("  Phytophthora infestans  "))
        val failed = awaitState { it.uiError != null && it.busy == null }
        assertEquals("Phytophthora infestans", failed.disease)
        assertEquals(UIError.Warning("query builder missing"), failed.uiError)
        assertTrue(failed.canRetryError)
        assertNull(failed.diagnosis)
        assertNull(failed.busy)
        assertEquals(emptyList(), diagnosisInputs)
        assertEquals(emptyList(), asking.inputs)
        diagnosisResolutionFailure = null
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        val answer = asking.next()
        assertEquals(AskKnowledgeParams("diagnosis query:Phytophthora infestans"), answer.param)
        answer.reply.complete(Result.success(knowledge))
        val recovered = awaitState { it.diagnosis != null && it.busy == null }
        assertEquals("reference diagnosis", recovered.diagnosis)
        assertNull(recovered.uiError)
        assertFalse(recovered.canRetryError)
        assertEquals(listOf("Phytophthora infestans"), diagnosisInputs)
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when product getter throws then diagnosis and documents survive and retry targets products`() = withViewModel {
        finishDiagnosis()
        productResolutionFailure = IllegalStateException("product builder missing")
        vm.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        val failed = awaitState { it.uiError != null && it.busy == null }
        assertEquals(UIError.Warning("product builder missing"), failed.uiError)
        assertEquals("reference diagnosis", failed.diagnosis)
        assertEquals(disease, failed.disease)
        assertTrue(failed.canRetryError)
        assertEquals(emptyList(), productInputs)
        assertEquals(emptyList(), searching.inputs)
        productResolutionFailure = null
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        val search = searching.next()
        assertEquals(SearchWebParams("specific product query"), search.param)
        search.reply.complete(Result.success(webResults))
        val recovered = awaitState { it.offers.isNotEmpty() && it.busy == null }
        assertEquals(listOf(ProductOffer("Product A", "https://example.org/product-a", "42 units")), recovered.offers)
        assertEquals("reference diagnosis", recovered.diagnosis)
        assertNull(recovered.uiError)
        assertFalse(recovered.canRetryError)
        assertEquals(listOf(BuildProductSearchParams(disease, documents)), productInputs)
        assertEquals(1, asking.inputs.size)
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when product search returns warning then retry uses same product query without rediagnosing`() = withViewModel {
        finishDiagnosis()
        vm.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        val initial = searching.next()
        initial.reply.complete(Result.failure(BusinessException.WarningException(null, "search-id", "search-key", "search offline")))
        val failed = awaitState { it.uiError != null && it.busy == null }
        assertEquals(UIError.Warning("search offline", "search-id", "search-key"), failed.uiError)
        assertEquals("reference diagnosis", failed.diagnosis)
        assertTrue(failed.canRetryError)
        awaitFinished(initial)
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        runCurrent()
        assertEquals(Busy.SearchingProducts, vm.state.value.busy, "Retry must resume products")
        assertEquals("reference diagnosis", vm.state.value.diagnosis)
        val retry = searching.next()
        assertEquals(initial.param, retry.param)
        retry.reply.complete(Result.success(webResults))
        val recovered = awaitState { it.offers.isNotEmpty() && it.busy == null }
        assertNull(recovered.uiError)
        assertEquals(List(2) { BuildProductSearchParams(disease, documents) }, productInputs)
        assertEquals(List(2) { SearchWebParams("specific product query") }, searching.inputs)
        assertEquals(1, asking.inputs.size)
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when calculation execute throws then retry preserves exact inputs diagnosis offers and form`() = withViewModel {
        finishProducts()
        calculating.executeFailure = IllegalStateException("calculator unavailable")
        vm.onUIEvent(DiagnosisUIEvent.OnShowDoseForm)
        vm.onUIEvent(DiagnosisUIEvent.OnCalculate("125,5", "m2", "7,25", "l"))
        val failed = awaitState { it.uiError != null && it.busy == null }
        assertEquals(UIError.Warning("calculator unavailable"), failed.uiError)
        assertEquals("reference diagnosis", failed.diagnosis)
        assertEquals(listOf(ProductOffer("Product A", "https://example.org/product-a", "42 units")), failed.offers)
        assertTrue(failed.doseFormVisible)
        assertTrue(failed.canRetryError)
        assertNull(failed.calculation)
        calculating.executeFailure = null
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        val retry = calculating.next()
        assertEquals(CalculateDoseParams(125.5, "m2", 7.25, "l"), retry.param)
        retry.reply.complete(Result.success(DoseCalculation(0.01255, 0.0909875, "l")))
        val recovered = awaitState { it.calculation != null && it.busy == null }
        assertEquals("Площадь: 0.013 га\nТребуется препарата: 0.091 л", recovered.calculation)
        assertEquals(failed.diagnosis, recovered.diagnosis)
        assertEquals(failed.offers, recovered.offers)
        assertFalse(recovered.doseFormVisible)
        assertFalse(recovered.canRetryError)
        assertNull(recovered.uiError)
        assertEquals(List(2) { CalculateDoseParams(125.5, "m2", 7.25, "l") }, calculating.inputs)
        assertEquals(1, asking.inputs.size)
        assertEquals(1, searching.inputs.size)
    }

    @Test
    fun `when warning is dismissed then prior payload stays and retry affordance clears without work`() = withViewModel {
        finishDiagnosis()
        vm.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        searching.next().reply.complete(Result.failure(IllegalStateException("search unavailable")))
        val failed = awaitState { it.uiError != null && it.busy == null }
        vm.onUIEvent(DiagnosisUIEvent.OnDismissError)
        assertEquals(failed.copy(uiError = null, canRetryError = false), vm.state.value)
        assertEquals(1, searching.inputs.size)
        assertEquals(1, asking.inputs.size)
    }

    @Test
    fun `when reset cancels diagnosis then late failed result cannot overwrite clean input state`() = withViewModel {
        finishPreparation()
        asking.swallowCancellation = true
        vm.onUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
        val pending = asking.next()
        vm.onUIEvent(DiagnosisUIEvent.OnReset)
        assertTrue(pending.job.isCancelled)
        assertEquals(DiagnosisUiState(busy = null), vm.state.value)
        pending.reply.complete(Result.failure(IllegalStateException("late diagnosis failure")))
        awaitFinished(pending)
        assertEquals(DiagnosisUiState(busy = null), vm.state.value)
        assertNull(saved.get<String>("diagnosis.pendingId"))
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when reset cancels diagnosis then late success cannot overwrite clean input state`() = withViewModel {
        finishPreparation()
        asking.swallowCancellation = true
        vm.onUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
        val pending = asking.next()
        vm.onUIEvent(DiagnosisUIEvent.OnReset)
        val expected = DiagnosisUiState(busy = null)
        assertTrue(pending.job.isCancelled)
        pending.reply.complete(Result.success(knowledge))
        awaitFinished(pending)
        assertEquals(expected, vm.state.value)
        assertEquals(emptyList(), productInputs)
        assertNull(saved.get<String>("diagnosis.completedId"))
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when owner clears during preparation then cancellation never becomes retryable error`() = withViewModel {
        vm
        val pending = preparation.next()
        store.clear()
        runCurrent()
        assertTrue(pending.job.isCancelled)
        assertEquals(DiagnosisUiState(), vm.state.value)
    }

    @Test
    fun `when pending diagnosis fails then request survives until successful retry and duplicate delivery is ignored`() = withViewModel {
        vm
        val prep = preparation.next()
        vm.onIncomingDiagnosis("route-request-42", disease)
        prep.reply.complete(Result.success(true))
        val initial = asking.next()
        initial.reply.complete(Result.failure(IllegalStateException("first diagnosis failed")))
        awaitState { it.uiError != null && it.busy == null }
        awaitFinished(initial)
        assertEquals("route-request-42", saved.get<String>("diagnosis.pendingId"))
        assertEquals(disease, saved.get<String>("diagnosis.pendingDisease"))
        assertNull(saved.get<String>("diagnosis.completedId"))
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        val retry = asking.next()
        assertEquals(initial.param, retry.param)
        retry.reply.complete(Result.success(knowledge))
        awaitState { it.diagnosis != null && it.busy == null }
        awaitFinished(retry)
        assertEquals("route-request-42", saved.get<String>("diagnosis.completedId"))
        assertNull(saved.get<String>("diagnosis.pendingId"))
        assertNull(saved.get<String>("diagnosis.pendingDisease"))
        vm.onIncomingDiagnosis("route-request-42", disease)
        runCurrent()
        assertEquals(List(2) { AskKnowledgeParams("diagnosis query:$disease") }, asking.inputs)
    }

    @Test
    fun `when restored diagnosis optional search fails then retry does not prepare or discard restored payload`() = withViewModel(
        mapOf("diagnosis" to Json.encodeToString(DiagnosisSnapshot(disease, "reference diagnosis", documents))),
    ) {
        assertEquals("reference diagnosis", vm.state.value.diagnosis)
        vm.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        val initial = searching.next()
        initial.reply.complete(Result.failure(IllegalStateException("restored search failed")))
        awaitState { it.uiError != null && it.busy == null }
        awaitFinished(initial)
        vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        runCurrent()
        assertEquals(Busy.SearchingProducts, vm.state.value.busy, "Retry must resume products, not prepare restored knowledge")
        assertEquals("reference diagnosis", vm.state.value.diagnosis)
        val retry = searching.next()
        assertEquals(initial.param, retry.param)
        retry.reply.complete(Result.success(webResults))
        val recovered = awaitState { it.offers.isNotEmpty() && it.busy == null }
        assertEquals("reference diagnosis", recovered.diagnosis)
        assertEquals(disease, recovered.disease)
        assertNull(recovered.uiError)
        assertEquals(emptyList(), preparation.inputs)
        assertEquals(emptyList(), asking.inputs)
        assertEquals(List(2) { BuildProductSearchParams(disease, documents) }, productInputs)
    }

    @Test
    fun `when preparation publishes ready then an immediate subscriber can start diagnosis without waiting for job completion`() = withViewModel {
        vm
        val initial = preparation.next()
        val reacted = observeReady({ it.busy == null && it.uiError == null }) {
            vm.onUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
        }

        initial.reply.complete(Result.success(true))

        val ready = awaitReaction(reacted)
        assertNull(ready.busy)
        assertNull(ready.uiError)
        assertEquals(Busy.Diagnosing, vm.state.value.busy, "Readiness must release the guard before notifying subscribers")
        val answer = asking.next()
        assertEquals(AskKnowledgeParams("diagnosis query:$disease"), answer.param)
        answer.reply.complete(Result.success(knowledge))
        val completed = awaitState { it.busy == null && it.diagnosis != null }
        assertEquals("reference diagnosis", completed.diagnosis)
        assertEquals(listOf(disease), diagnosisInputs)
        assertEquals(listOf(Unit), preparation.inputs)
        assertNull(completed.uiError)
    }

    @Test
    fun `when successful steps publish ready then immediate subscribers can chain diagnosis products and dose without dropped actions`() = withViewModel {
        finishPreparation()
        val productsReaction = observeReady({ it.busy == null && it.diagnosis != null }) {
            vm.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        }
        val doseReaction = observeReady({ it.busy == null && it.offers.isNotEmpty() }) {
            vm.onUIEvent(DiagnosisUIEvent.OnShowDoseForm)
            vm.onUIEvent(DiagnosisUIEvent.OnCalculate("125,5", "m2", "7,25", "l"))
        }
        vm.onUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
        asking.next().reply.complete(Result.success(knowledge))

        val diagnosed = awaitReaction(productsReaction)
        assertEquals("reference diagnosis", diagnosed.diagnosis)
        assertEquals(Busy.SearchingProducts, vm.state.value.busy, "First ready emission must accept products immediately")
        val search = searching.next()
        assertEquals(SearchWebParams("specific product query"), search.param)
        search.reply.complete(Result.success(webResults))

        val products = awaitReaction(doseReaction)
        assertEquals(listOf(ProductOffer("Product A", "https://example.org/product-a", "42 units")), products.offers)
        assertEquals(Busy.Calculating, vm.state.value.busy, "Products readiness must accept dose immediately")
        val calculation = calculating.next()
        assertEquals(CalculateDoseParams(125.5, "m2", 7.25, "l"), calculation.param)
        calculation.reply.complete(Result.success(DoseCalculation(0.01255, 0.0909875, "l")))

        val completed = awaitState { it.busy == null && it.calculation != null }
        assertEquals("Площадь: 0.013 га\nТребуется препарата: 0.091 л", completed.calculation)
        assertEquals("reference diagnosis", completed.diagnosis)
        assertEquals(products.offers, completed.offers)
        assertFalse(completed.doseFormVisible)
        assertNull(completed.uiError)
        assertEquals(listOf(Unit), preparation.inputs)
        assertEquals(listOf(disease), diagnosisInputs)
        assertEquals(listOf(AskKnowledgeParams("diagnosis query:$disease")), asking.inputs)
        assertEquals(listOf(BuildProductSearchParams(disease, documents)), productInputs)
        assertEquals(listOf(SearchWebParams("specific product query")), searching.inputs)
        assertEquals(listOf(CalculateDoseParams(125.5, "m2", 7.25, "l")), calculating.inputs)
    }

    @Test
    fun `when failed product step publishes ready then immediate subscriber retry runs same action and retains diagnosis`() = withViewModel {
        finishDiagnosis()
        vm.onUIEvent(DiagnosisUIEvent.OnFindProducts)
        val initial = searching.next()
        val reacted = observeReady({ it.busy == null && it.uiError != null && it.canRetryError }) {
            vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        }

        initial.reply.complete(Result.failure(BusinessException.WarningException(null, "retry-id", "retry-key", "search offline")))

        val failed = awaitReaction(reacted)
        assertEquals(UIError.Warning("search offline", "retry-id", "retry-key"), failed.uiError)
        assertEquals("reference diagnosis", failed.diagnosis)
        assertTrue(failed.canRetryError)
        assertEquals(Busy.SearchingProducts, vm.state.value.busy, "Published retry readiness must not leave the failed Job guarding the action")
        assertNull(vm.state.value.uiError)
        val retry = searching.next()
        assertEquals(initial.param, retry.param)
        retry.reply.complete(Result.success(webResults))

        val completed = awaitState { it.busy == null && it.offers.isNotEmpty() }
        assertEquals("reference diagnosis", completed.diagnosis)
        assertNull(completed.uiError)
        assertFalse(completed.canRetryError)
        assertEquals(List(2) { SearchWebParams("specific product query") }, searching.inputs)
        assertEquals(List(2) { BuildProductSearchParams(disease, documents) }, productInputs)
        assertEquals(1, asking.inputs.size)
        assertEquals(listOf(Unit), preparation.inputs)
    }

    @Test
    fun `when failed preparation publishes ready then immediate subscriber can retry mandatory preparation`() = withViewModel {
        vm
        val initial = preparation.next()
        val reacted = observeReady({ it.busy == null && it.uiError != null && it.canRetryError }) {
            vm.onUIEvent(DiagnosisUIEvent.OnRetry)
        }

        initial.reply.complete(Result.failure(BusinessException.WarningException(null, "prepare-id", "prepare-key", "index failed")))

        val failed = awaitReaction(reacted)
        assertEquals(UIError.Blocking("index failed", "prepare-id", "prepare-key"), failed.uiError)
        assertEquals(Busy.PreparingKnowledge, vm.state.value.busy, "Mandatory retry must be accepted on the first readiness emission")
        assertNull(vm.state.value.uiError)
        preparation.next().reply.complete(Result.success(true))
        assertEquals(DiagnosisUiState(busy = null), awaitState { it.busy == null && it.uiError == null })
        assertEquals(listOf(Unit, Unit), preparation.inputs)
        assertEquals(emptyList(), diagnosisInputs)
        assertEquals(emptyList(), asking.inputs)
    }

    private fun withViewModel(savedValues: Map<String, Any?> = emptyMap(), block: suspend Fixture.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture(this, savedValues)
        try { fixture.block() }
        finally {
            fixture.store.clear()
            fixture.releaseReplies()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    private class Fixture(private val scope: TestScope, savedValues: Map<String, Any?>) {
        val saved = SavedStateHandle(savedValues)
        val store = ViewModelStore()
        val preparation = DeferredUseCase<Unit, Boolean>()
        val asking = DeferredUseCase<AskKnowledgeParams, KnowledgeAnswer>()
        val searching = DeferredUseCase<SearchWebParams, List<WebSearchResult>>()
        val calculating = DeferredUseCase<CalculateDoseParams, DoseCalculation>()
        val diagnosisInputs = mutableListOf<String>()
        val productInputs = mutableListOf<BuildProductSearchParams>()
        var prepareResolutionFailure: Throwable? = null
        var diagnosisResolutionFailure: Throwable? = null
        var productResolutionFailure: Throwable? = null
        private val useCases = object : DiagnosisUseCases {
            override val prepare: UseCase<Unit, Boolean>
                get() { prepareResolutionFailure?.let { throw it }; return preparation }
            override val buildDiagnosisQuery: UseCase<String, String>
                get() {
                    diagnosisResolutionFailure?.let { throw it }
                    return object : UseCase<String, String> {
                        override suspend fun execute(param: String): Result<String> {
                            diagnosisInputs += param
                            return Result.success("diagnosis query:$param")
                        }
                    }
                }
            override val buildProductQuery: UseCase<BuildProductSearchParams, String?>
                get() {
                    productResolutionFailure?.let { throw it }
                    return object : UseCase<BuildProductSearchParams, String?> {
                        override suspend fun execute(param: BuildProductSearchParams): Result<String?> {
                            productInputs += param
                            return Result.success("specific product query")
                        }
                    }
                }
            override val ask: UseCase<AskKnowledgeParams, KnowledgeAnswer> get() = asking
            override val search: UseCase<SearchWebParams, List<WebSearchResult>> get() = searching
            override val calculate: UseCase<CalculateDoseParams, DoseCalculation> get() = calculating
        }
        val vm by lazy { DiagnosisViewModel(saved, useCases).also { store.put("diagnosis-test", it) } }
        suspend fun awaitState(predicate: (DiagnosisUiState) -> Boolean) = realAwait { vm.state.first(predicate) }.also { runCurrent() }
        // Unconfined runs the action synchronously inside the readiness notification, before
        // the publishing coroutine can finish. No join/delay/poll is allowed before dispatch.
        fun observeReady(predicate: (DiagnosisUiState) -> Boolean, action: (DiagnosisUiState) -> Unit): Deferred<DiagnosisUiState> =
            scope.backgroundScope.async(UnconfinedTestDispatcher(scope.testScheduler)) {
                vm.state.first(predicate).also(action)
            }
        suspend fun awaitReaction(reaction: Deferred<DiagnosisUiState>): DiagnosisUiState =
            realAwait { reaction.await() }.also { runCurrent() }
        suspend fun awaitFinished(pending: Pending<*, *>) { realAwait { pending.job.join() }; runCurrent() }
        suspend fun finishPreparation() {
            vm
            val pending = preparation.next()
            pending.reply.complete(Result.success(true))
            awaitState { it.busy == null && it.uiError == null }
            awaitFinished(pending)
        }
        suspend fun finishDiagnosis() {
            finishPreparation()
            vm.onUIEvent(DiagnosisUIEvent.OnDiagnose(disease))
            val pending = asking.next()
            pending.reply.complete(Result.success(knowledge))
            awaitState { it.diagnosis != null && it.busy == null }
            awaitFinished(pending)
        }
        suspend fun finishProducts() {
            finishDiagnosis()
            vm.onUIEvent(DiagnosisUIEvent.OnFindProducts)
            val pending = searching.next()
            pending.reply.complete(Result.success(webResults))
            awaitState { it.offers.isNotEmpty() && it.busy == null }
            awaitFinished(pending)
        }
        fun runCurrent() = scope.runCurrent()
        fun releaseReplies() { listOf(preparation, asking, searching, calculating).forEach { it.releaseReplies() } }
    }

    private class DeferredUseCase<P, R> : UseCase<P, R> {
        val inputs = mutableListOf<P>()
        var executeFailure: Throwable? = null
        var swallowCancellation = false
        private val pending = Channel<Pending<P, R>>(Channel.UNLIMITED)
        private val replies = mutableListOf<CompletableDeferred<*>>()
        override suspend fun execute(param: P): Result<R> {
            inputs += param
            executeFailure?.let { throw it }
            val request = Pending<P, R>(param, currentCoroutineContext()[Job]!!)
            replies += request.reply
            pending.send(request)
            return try { request.reply.await() } catch (cancelled: CancellationException) {
                if (!swallowCancellation) throw cancelled
                withContext(NonCancellable) { request.reply.await() }
            }
        }
        suspend fun next() = realAwait { pending.receive() }
        fun releaseReplies() { replies.forEach { it.cancel() } }
    }

    private class Pending<P, R>(val param: P, val job: Job) {
        val reply = CompletableDeferred<Result<R>>()
    }

    private companion object {
        const val disease = "Phytophthora infestans"
        val documents = listOf(RetrievedDocument(text = "reference pathogen details", relevance = 0.91f, section = "Pathogen", title = disease))
        val knowledge = KnowledgeAnswer("reference diagnosis", documents)
        val webResults = listOf(WebSearchResult("Product A", "https://example.org/product-a", "42 units"))
        suspend fun <T> realAwait(block: suspend () -> T): T = withContext(Dispatchers.Default) {
            withTimeout(5_000) { block() }
        }
    }
}
