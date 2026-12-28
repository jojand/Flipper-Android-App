package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.core.di.AppGraph
import com.flipperdevices.core.ktx.jre.FlipperDispatchers
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Keeps the stream independent of the screen, because the normal connection
 * has to be restored even if the screen is already gone
 */
@SingleIn(AppGraph::class)
class StreamController @Inject constructor(
    private val session: StreamSession
) {
    private val scope = CoroutineScope(SupervisorJob() + FlipperDispatchers.workStealingDispatcher)
    private val state = MutableStateFlow<StreamState>(StreamState.Idle)
    private var stop: CompletableDeferred<Unit>? = null

    fun getState(): StateFlow<StreamState> = state.asStateFlow()

    /**
     * Does nothing if the previous stream still runs or restores the connection
     */
    @Synchronized
    fun start() {
        if (stop != null) return
        val newStop = CompletableDeferred<Unit>()
        stop = newStop
        scope.launch {
            val result = session.run(newStop) { onState(newStop, it) }
            onFinished(result)
        }
    }

    @Synchronized
    fun stop() {
        val currentStop = stop ?: return
        currentStop.complete(Unit)
        state.value = StreamState.Finishing
    }

    /**
     * Forgets the last result, a running stream is not affected
     */
    @Synchronized
    fun reset() {
        if (stop == null) state.value = StreamState.Idle
    }

    /**
     * Preparation goes on for a while after the stop, but it already looks like finishing
     */
    @Synchronized
    private fun onState(currentStop: CompletableDeferred<Unit>, newState: StreamState) {
        state.value = if (currentStop.isCompleted) StreamState.Finishing else newState
    }

    @Synchronized
    private fun onFinished(result: StreamState) {
        stop = null
        state.value = result
    }
}
