package com.flipperdevices.subghzstream.impl.viewmodel

import com.flipperdevices.bridge.connection.orchestrator.api.FDeviceOrchestrator
import com.flipperdevices.bridge.connection.orchestrator.api.model.FDeviceConnectStatus
import com.flipperdevices.core.ui.lifecycle.DecomposeViewModel
import com.flipperdevices.subghzstream.impl.session.StreamController
import com.flipperdevices.subghzstream.impl.session.StreamState
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * @param isConnected whether the normal connection is ready, a stream can't be started without it
 */
data class SubGhzStreamScreenState(
    val stream: StreamState,
    val isConnected: Boolean
)

class SubGhzStreamViewModel @Inject constructor(
    private val controller: StreamController,
    orchestrator: FDeviceOrchestrator
) : DecomposeViewModel() {
    init {
        controller.reset()
    }

    private val state = combine(controller.getState(), orchestrator.getState()) { stream, connection ->
        SubGhzStreamScreenState(stream, connection is FDeviceConnectStatus.Connected)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SubGhzStreamScreenState(
            stream = controller.getState().value,
            isConnected = orchestrator.getState().value is FDeviceConnectStatus.Connected
        )
    )

    fun getState(): StateFlow<SubGhzStreamScreenState> = state

    fun start() = controller.start()

    fun stop() = controller.stop()

    override fun onDestroy() {
        controller.stop()
        super.onDestroy()
    }
}
