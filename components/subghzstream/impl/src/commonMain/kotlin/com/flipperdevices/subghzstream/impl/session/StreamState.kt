package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.subghzstream.impl.validator.StreamCounters
import com.flipperdevices.subghzstream.impl.validator.StreamVerdict

enum class StreamPreparation {
    INSTALLING,
    STARTING,
    CONNECTING
}

/**
 * @param samplesPerSecond speed in the last seconds, not the average of the whole stream
 * @param hasNoData nothing arrives for a while: either it is silent on the air or Flipper is stuck
 */
data class StreamProgress(
    val counters: StreamCounters = StreamCounters(),
    val durationMs: Long = 0,
    val samplesPerSecond: Long = 0,
    val bytesPerSecond: Long = 0,
    val hasNoData: Boolean = false
)

sealed interface StreamError {
    data object NoPermission : StreamError
    data object NotConnected : StreamError
    data object Synchronizing : StreamError
    data object AppRefused : StreamError

    /**
     * Flipper sent something what this version of the application doesn't understand
     */
    data object UnknownFormat : StreamError

    data class Other(val message: String) : StreamError
}

sealed interface StreamState {
    data object Idle : StreamState

    data class Preparing(val step: StreamPreparation) : StreamState

    data class Receiving(val progress: StreamProgress) : StreamState

    /**
     * Stream is over or cancelled, the normal connection is being restored
     */
    data object Finishing : StreamState

    data class Finished(val progress: StreamProgress, val verdict: StreamVerdict) : StreamState

    data class Failed(val error: StreamError) : StreamState
}

fun StreamState.isRunning(): Boolean = when (this) {
    is StreamState.Preparing,
    is StreamState.Receiving,
    StreamState.Finishing -> true

    StreamState.Idle,
    is StreamState.Finished,
    is StreamState.Failed -> false
}
