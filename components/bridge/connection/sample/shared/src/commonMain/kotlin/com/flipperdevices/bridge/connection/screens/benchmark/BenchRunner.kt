package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.error
import com.flipperdevices.subghzstream.link.BenchDataSource
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchProtocol
import com.flipperdevices.subghzstream.link.BenchTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

private const val END_TIMEOUT_MS = 10_000L
private const val STOP_TIMEOUT_MS = 5000L

// RPC response reader doesn't keep the order, so data may arrive after the end message
private const val STRAGGLERS_MS = 500L
private const val PROGRESS_MS = 500L
private const val MS_IN_SECOND = 1000L

/**
 * A single measurement, the same for all types of the link
 */
class BenchRunner(
    private val transport: BenchTransport,
    private val captureStorage: BenchCaptureStorage,
    private val onProgress: (BenchStatsSnapshot) -> Unit
) : LogTagProvider {
    override val TAG = "BenchRunner"

    suspend fun run(config: BenchConfig, runId: Int): BenchResult {
        val linkInfo = transport.getLinkInfo()
        val stats = BenchStats()
        val capture = if (config.source == BenchDataSource.LIVE) BenchLiveCapture() else null
        val end = CompletableDeferred<BenchMessage.End>()

        coroutineScope {
            val jobs = listOf(
                // Undispatched, so we are subscribed before Flipper starts to send
                launch(start = CoroutineStart.UNDISPATCHED) { collect(runId, stats, capture, end) },
                launch { showProgress(stats) }
            )
            try {
                transport.sendStart(config.toStart(runId))
                // Flipper finishes earlier only if something went wrong
                withTimeoutOrNull(config.durationSec * MS_IN_SECOND) { end.await() }
            } finally {
                withContext(NonCancellable) {
                    withTimeoutOrNull(STOP_TIMEOUT_MS) { transport.sendStop() }
                }
            }
            withTimeoutOrNull(END_TIMEOUT_MS) { end.await() }
            delay(STRAGGLERS_MS)
            jobs.forEach { it.cancel() }
        }

        val endMessage = withTimeoutOrNull(1) { end.await() }
        return BenchResult(
            config = config,
            link = linkInfo,
            stats = stats.snapshot(endMessage),
            end = endMessage,
            live = capture?.let { getLiveReport(it, endMessage) }
        )
    }

    private suspend fun getLiveReport(
        capture: BenchLiveCapture,
        end: BenchMessage.End?
    ): BenchLiveReport = withContext(Dispatchers.Default) {
        val stream = capture.decode()
        val file = try {
            captureStorage.save(stream)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            // Result of the run is still valid
            error(e) { "Failed to save the capture" }
            null
        }
        stream.report(end).copy(file = file)
    }

    private suspend fun collect(
        runId: Int,
        stats: BenchStats,
        capture: BenchLiveCapture?,
        end: CompletableDeferred<BenchMessage.End>
    ) = transport.packets().collect { packet ->
        val message = BenchProtocol.decode(packet.bytes)
        if (message?.runId != runId) return@collect
        when (message) {
            is BenchMessage.Data -> {
                stats.onPacket(message, packet.arrivalMs)
                capture?.onPacket(message, packet.bytes)
            }
            is BenchMessage.End -> end.complete(message)
        }
    }

    private suspend fun showProgress(stats: BenchStats) {
        while (currentCoroutineContext().isActive) {
            delay(PROGRESS_MS)
            onProgress(stats.snapshot())
        }
    }
}
