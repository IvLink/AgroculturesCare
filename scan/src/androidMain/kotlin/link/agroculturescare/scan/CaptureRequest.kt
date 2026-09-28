package link.agroculturescare.scan

import java.util.concurrent.atomic.AtomicReference

/** Один запрос захватывает не больше одного кадра, включая положение области в превью. */
internal class CaptureRequest {
    private sealed interface State {
        data object Idle : State
        data class Requested(val centerYFraction: Float) : State
        data object Processing : State
        data object Closed : State
    }

    private val state = AtomicReference<State>(State.Idle)

    fun request(centerYFraction: Float = 0.5f): Boolean = state.compareAndSet(
        State.Idle,
        State.Requested(centerYFraction.coerceIn(0f, 1f))
    )

    fun claim(): Float? {
        val requested = state.get() as? State.Requested ?: return null
        return if (state.compareAndSet(requested, State.Processing)) {
            requested.centerYFraction
        } else null
    }

    fun cancel() {
        val requested = state.get() as? State.Requested ?: return
        state.compareAndSet(requested, State.Idle)
    }

    fun finish() {
        state.compareAndSet(State.Processing, State.Idle)
    }

    fun close() {
        state.set(State.Closed)
    }
}
