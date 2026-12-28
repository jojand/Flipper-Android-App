package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import com.flipperdevices.core.log.warn
import com.flipperdevices.subghzstream.impl.validator.StreamValidator
import com.flipperdevices.subghzstream.link.BenchDataSource
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchProtocol
import com.flipperdevices.subghzstream.link.BenchStart
import com.flipperdevices.subghzstream.link.BenchTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val PAYLOAD_SIZE = 243
private const val PROGRESS_MS = 500L
private const val STOP_TIMEOUT_MS = 5000L
private const val END_TIMEOUT_MS = 10_000L

/**
 * Receives one stream over an already opened link
 */
internal class StreamReceiver(
    private val transport: BenchTransport,
    private val runId: Int,
    private val timeSource: TimeSource,
    private val onState: (StreamState) -> Unit
) : LogTagProvider {
    override val TAG = "StreamReceiver"

    private sealed interface Completion {
        data class End(val message: BenchMessage.End) : Completion
        data object UnknownFormat : Completion
        data object LinkLost : Completion
    }

    private val validator = StreamValidator()
    private val rate = StreamRateMeter()

    /**
     * Must not be cancelled, because then Flipper isn't asked to stop. Complete [stop] instead.
     */
    suspend fun receive(stop: Deferred<Unit>): StreamState = coroutineScope {
        val completion = CompletableDeferred<Completion>()
        // Undispatched, so we are subscribed before Flipper starts to send
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) { completion.complete(collect()) }
        val start = timeSource.markNow()
        var progressJob = launch { }
        try {
            transport.sendStart(
                BenchStart(
                    runId = runId,
                    payloadSize = PAYLOAD_SIZE,
                    source = BenchDataSource.LIVE
                )
            )
            progressJob = launch { showProgress(start) }
            select {
                stop.onAwait { info { "Stop is requested" } }
                completion.onAwait { info { "Stream is completed by $it" } }
            }
        } finally {
            // Joined, otherwise it may replace the next state
            progressJob.cancelAndJoin()
            onState(StreamState.Finishing)
            if (!completion.isCompleted) {
                withTimeoutOrNull(STOP_TIMEOUT_MS) { transport.sendStop() }
                withTimeoutOrNull(END_TIMEOUT_MS) { completion.await() } ?: warn { "End never arrived" }
            }
            collectJob.cancel()
        }
        val result = if (completion.isCompleted) completion.await() else null
        getFinalState(result, start)
    }

    private fun getFinalState(completion: Completion?, start: TimeMark): StreamState {
        if (completion == Completion.UnknownFormat) return StreamState.Failed(StreamError.UnknownFormat)
        val end = (completion as? Completion.End)?.message
        val verdict = validator.finish(end)
        info { "Verdict: $verdict, ${validator.getCounters()}, $end" }
        val durationMs = end?.elapsedMs ?: start.elapsedNow().inWholeMilliseconds
        return StreamState.Finished(StreamProgress(validator.getCounters(), durationMs), verdict)
    }

    private suspend fun collect(): Completion = try {
        transport.packets().mapNotNull { onPacket(it.bytes) }.firstOrNull() ?: Completion.LinkLost
    } catch (e: CancellationException) {
        throw e
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        warn { "Link is lost: $e" }
        Completion.LinkLost
    }

    /**
     * @return null if stream goes on
     */
    private fun onPacket(bytes: ByteArray): Completion? {
        val message = BenchProtocol.decode(bytes)
        return when {
            message == null -> Completion.UnknownFormat
            message.runId != runId -> null
            message is BenchMessage.End -> Completion.End(message)
            message is BenchMessage.Data && !validator.onPacket(message, bytes) -> Completion.UnknownFormat
            else -> null
        }
    }

    private suspend fun showProgress(start: TimeMark) {
        while (true) {
            onState(StreamState.Receiving(rate.update(validator.getCounters(), start.elapsedNow())))
            delay(PROGRESS_MS)
        }
    }
}
