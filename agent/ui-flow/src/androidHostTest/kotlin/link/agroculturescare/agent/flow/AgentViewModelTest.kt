package link.agroculturescare.agent.flow

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import link.agroculturescare.AgentProgressReader
import link.agroculturescare.AgentUIEvent
import link.agroculturescare.AgentUiState
import link.agroculturescare.agent.model.AgentRunProgress
import link.agroculturescare.agent.model.AgentUseCases
import link.agroculturescare.agent.model.AskAgentParams
import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.core.usecase.UseCase
import link.agroculturescare.error.UIError
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class AgentViewModelTest {
    @Test
    fun `when preparation getter throws then blocking error appears without execution and retry prepares`() = withViewModel {
        prepareResolutionFailure = IllegalStateException("embedder missing")
        vm
        assertEquals(AgentUiState.Failure(UIError.Blocking("embedder missing")), awaitState { it is AgentUiState.Failure })
        assertEquals(emptyList(), prepares)
        vm.onUIEvent(AgentUIEvent.OnAsk("not ready"))
        runCurrent()
        assertEquals(emptyList(), questions)
        prepareResolutionFailure = null
        vm.onUIEvent(AgentUIEvent.OnRetry)
        val retry = awaitPrepare()
        assertEquals(Unit, retry.param)
        assertEquals(AgentUiState.PreparingKnowledge, vm.state.value)
        retry.reply.complete(Result.success(true))
        assertEquals(AgentUiState.Idle, awaitState { it == AgentUiState.Idle })
        assertEquals(listOf(Unit), prepares)
    }

    @Test
    fun `when preparation returns warning then mandatory blocker preserves metadata and retries preparation`() = withViewModel {
        vm
        val pending = awaitPrepare()
        pending.reply.complete(Result.failure(BusinessException.WarningException(null, "prep-id", "prep-key", "index failed")))
        assertEquals(AgentUiState.Failure(UIError.Blocking("index failed", "prep-id", "prep-key")), awaitState { it is AgentUiState.Failure })
        awaitFinished(pending)
        vm.onUIEvent(AgentUIEvent.OnRetry)
        awaitPrepare().reply.complete(Result.success(true))
        assertEquals(AgentUiState.Idle, awaitState { it == AgentUiState.Idle })
        assertEquals(listOf(Unit, Unit), prepares)
        assertEquals(emptyList(), questions)
    }

    @Test
    fun `when preparation execute throws then mandatory blocker replaces loading`() = withViewModel {
        prepareExecuteFailure = IllegalArgumentException("cannot prepare")
        vm
        assertEquals(AgentUiState.Failure(UIError.Blocking("cannot prepare")), awaitState { it is AgentUiState.Failure })
        assertEquals(listOf(Unit), prepares)
        assertEquals(emptyList(), questions)
    }

    @Test
    fun `when preparation is pending then ask and duplicate retry cannot resolve agent`() = withViewModel {
        vm
        val pending = awaitPrepare()
        vm.onUIEvent(AgentUIEvent.OnAsk("premature question"))
        vm.onUIEvent(AgentUIEvent.OnRetry)
        runCurrent()
        assertEquals(AgentUiState.PreparingKnowledge, vm.state.value)
        assertEquals(0, askResolutions)
        assertEquals(emptyList(), questions)
        assertEquals(listOf(Unit), prepares)
        pending.reply.complete(Result.success(true))
        awaitState { it == AgentUiState.Idle }
    }

    @Test
    fun `when ask getter throws then warning retains question and retry sends same normalized query`() = withViewModel {
        finishPreparation()
        askResolutionFailure = IllegalStateException("agent unavailable")
        vm.onUIEvent(AgentUIEvent.OnAsk("  tomato disease?  "))
        assertEquals(AgentUiState.Question("tomato disease?", UIError.Warning("agent unavailable")), awaitState { it is AgentUiState.Question })
        assertEquals(emptyList(), questions)
        askResolutionFailure = null
        vm.onUIEvent(AgentUIEvent.OnRetry)
        val pending = awaitAsk()
        assertEquals(AskAgentParams("tomato disease?"), pending.param)
        pending.reply.complete(Result.success("specific answer"))
        assertEquals(AgentUiState.Answer("tomato disease?", "specific answer", emptyList()), awaitState { it is AgentUiState.Answer })
        assertEquals(listOf(AskAgentParams("tomato disease?")), questions)
        assertEquals(listOf(Unit), prepares)
    }

    @Test
    fun `when ask returns business warning then metadata survives and retry does not reprepare or duplicate active work`() = withViewModel {
        finishPreparation()
        vm.onUIEvent(AgentUIEvent.OnAsk("humidity question"))
        val first = awaitAsk()
        first.reply.complete(Result.failure(BusinessException.WarningException(null, "ask-id", "ask-key", "tool offline")))
        assertEquals(AgentUiState.Question("humidity question", UIError.Warning("tool offline", "ask-id", "ask-key")), awaitState { it is AgentUiState.Question })
        awaitFinished(first)
        vm.onUIEvent(AgentUIEvent.OnRetry)
        val retry = awaitAsk()
        vm.onUIEvent(AgentUIEvent.OnRetry)
        vm.onUIEvent(AgentUIEvent.OnAsk("must not replace active question"))
        runCurrent()
        assertEquals(List(2) { AskAgentParams("humidity question") }, questions)
        retry.reply.complete(Result.success("recovered answer"))
        assertEquals(AgentUiState.Answer("humidity question", "recovered answer", emptyList()), awaitState { it is AgentUiState.Answer })
        assertEquals(listOf(Unit), prepares)
    }

    @Test
    fun `when ask execute throws then warning retains question instead of escaping scope`() = withViewModel {
        finishPreparation()
        askExecuteFailure = IllegalArgumentException("ask threw")
        vm.onUIEvent(AgentUIEvent.OnAsk("retained question"))
        assertEquals(AgentUiState.Question("retained question", UIError.Warning("ask threw")), awaitState { it is AgentUiState.Question })
        assertEquals(listOf(AskAgentParams("retained question")), questions)
    }

    @Test
    fun `when ask returns blocking business failure then blocker retains query and retry targets ask`() = withViewModel {
        finishPreparation()
        vm.onUIEvent(AgentUIEvent.OnAsk("blocking query"))
        val first = awaitAsk()
        first.reply.complete(Result.failure(BusinessException.BlockingException(null, "model-id", "model-key", "model failed")))
        assertEquals(AgentUiState.Failure(UIError.Blocking("model failed", "model-id", "model-key"), "blocking query"), awaitState { it is AgentUiState.Failure })
        awaitFinished(first)
        vm.onUIEvent(AgentUIEvent.OnRetry)
        awaitAsk().reply.complete(Result.success("model recovered"))
        assertEquals(AgentUiState.Answer("blocking query", "model recovered", emptyList()), awaitState { it is AgentUiState.Answer })
        assertEquals(List(2) { AskAgentParams("blocking query") }, questions)
        assertEquals(listOf(Unit), prepares)
    }

    @Test
    fun `when warning is dismissed then question remains without triggering any new work`() = withViewModel {
        finishPreparation()
        vm.onUIEvent(AgentUIEvent.OnAsk("keep my question"))
        awaitAsk().reply.complete(Result.failure(IllegalStateException("temporary failure")))
        awaitState { it is AgentUiState.Question }
        vm.onUIEvent(AgentUIEvent.OnDismissError)
        assertEquals(AgentUiState.Question("keep my question"), vm.state.value)
        assertEquals(listOf(AskAgentParams("keep my question")), questions)
        assertEquals(listOf(Unit), prepares)
    }

    @Test
    fun `when user cancels ask then late failed result cannot overwrite idle with an error`() = withViewModel {
        finishPreparation()
        swallowAskCancellation = true
        vm.onUIEvent(AgentUIEvent.OnAsk("cancel me"))
        val pending = awaitAsk()
        vm.onUIEvent(AgentUIEvent.OnCancel)
        assertEquals(AgentUiState.Idle, vm.state.value)
        assertTrue(pending.job.isCancelled)
        pending.reply.complete(Result.failure(IllegalStateException("late tool failure")))
        awaitFinished(pending)
        assertEquals(AgentUiState.Idle, vm.state.value)
        assertEquals(listOf(AskAgentParams("cancel me")), questions)
    }

    @Test
    fun `when owner clears during preparation then cancellation is not presented as failure`() = withViewModel {
        vm
        val pending = awaitPrepare()
        store.clear()
        runCurrent()
        assertTrue(pending.job.isCancelled)
        assertEquals(AgentUiState.PreparingKnowledge, vm.state.value)
        assertEquals(emptyList(), questions)
    }

    private fun withViewModel(block: suspend Fixture.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture(this)
        try { fixture.block() }
        finally {
            fixture.store.clear()
            fixture.releaseReplies()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    private class Fixture(private val scope: TestScope) {
        val store = ViewModelStore()
        val prepares = mutableListOf<Unit>()
        val questions = mutableListOf<AskAgentParams>()
        private val replies = mutableListOf<CompletableDeferred<*>>()
        private val pendingPrepares = Channel<Pending<Unit, Boolean>>(Channel.UNLIMITED)
        private val pendingAsks = Channel<Pending<AskAgentParams, String>>(Channel.UNLIMITED)
        var prepareResolutionFailure: Throwable? = null
        var prepareExecuteFailure: Throwable? = null
        var askResolutionFailure: Throwable? = null
        var askExecuteFailure: Throwable? = null
        var askResolutions = 0
        var swallowAskCancellation = false
        private val useCases = object : AgentUseCases {
            override val prepare: UseCase<Unit, Boolean>
                get() {
                    prepareResolutionFailure?.let { throw it }
                    return object : UseCase<Unit, Boolean> {
                        override suspend fun execute(param: Unit): Result<Boolean> {
                            prepares += param
                            prepareExecuteFailure?.let { throw it }
                            val pending = Pending<Unit, Boolean>(param, currentCoroutineContext()[Job]!!)
                            replies += pending.reply
                            pendingPrepares.send(pending)
                            return pending.reply.await()
                        }
                    }
                }
            override val ask: UseCase<AskAgentParams, String>
                get() {
                    askResolutions++
                    askResolutionFailure?.let { throw it }
                    return object : UseCase<AskAgentParams, String> {
                        override suspend fun execute(param: AskAgentParams): Result<String> {
                            questions += param
                            askExecuteFailure?.let { throw it }
                            val pending = Pending<AskAgentParams, String>(param, currentCoroutineContext()[Job]!!)
                            replies += pending.reply
                            pendingAsks.send(pending)
                            return try { pending.reply.await() } catch (cancelled: CancellationException) {
                                if (!swallowAskCancellation) throw cancelled
                                withContext(NonCancellable) { pending.reply.await() }
                            }
                        }
                    }
                }
        }
        private val progress = object : AgentProgressReader {
            override val state = MutableStateFlow(AgentRunProgress())
        }
        val vm by lazy { AgentViewModel(useCases, progress).also { store.put("agent-test", it) } }
        suspend fun awaitPrepare() = realAwait { pendingPrepares.receive() }
        suspend fun awaitAsk() = realAwait { pendingAsks.receive() }
        suspend fun awaitState(predicate: (AgentUiState) -> Boolean): AgentUiState = realAwait { vm.state.first(predicate) }.also { runCurrent() }
        suspend fun awaitFinished(pending: Pending<*, *>) { realAwait { pending.job.join() }; runCurrent() }
        suspend fun finishPreparation() {
            vm
            val pending = awaitPrepare()
            pending.reply.complete(Result.success(true))
            awaitState { it == AgentUiState.Idle }
            awaitFinished(pending)
        }
        fun runCurrent() = scope.runCurrent()
        fun releaseReplies() { replies.forEach { it.cancel() } }
    }

    private class Pending<P, R>(val param: P, val job: Job) {
        val reply = CompletableDeferred<Result<R>>()
    }

    private companion object {
        suspend fun <T> realAwait(block: suspend () -> T): T = withContext(Dispatchers.Default) {
            withTimeout(5_000) { block() }
        }
    }
}
