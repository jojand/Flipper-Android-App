package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.feature.provider.api.FFeatureProvider
import com.flipperdevices.bridge.connection.feature.provider.api.getSync
import com.flipperdevices.bridge.connection.feature.rpc.api.FRpcFeatureApi
import com.flipperdevices.bridge.connection.feature.serialspeed.api.FSpeedFeatureApi
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.error
import com.flipperdevices.core.log.info
import com.flipperdevices.core.ui.lifecycle.DecomposeViewModel
import dev.zacsweers.metro.Inject
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// New connection parameters are applied asynchronously and Android has no callback for them
private const val LINK_SETTLE_MS = 3000L
private const val END_TIMEOUT_MS = 10_000L
private const val STOP_TIMEOUT_MS = 5000L

// Response reader doesn't keep the order, so data may arrive after the end message
private const val STRAGGLERS_MS = 500L
private const val PROGRESS_MS = 500L
private const val MS_IN_SECOND = 1000L
private const val MAX_RUN_ID = 0xFFFF

class BenchmarkViewModel @Inject constructor(
    private val featureProvider: FFeatureProvider
) : DecomposeViewModel(), LogTagProvider {
    override val TAG = "BenchmarkViewModel"

    private val state = MutableStateFlow(BenchmarkState())
    private var runJob: Job? = null
    private var lastRunId = 0

    fun getState() = state.asStateFlow()

    fun onConfigChange(config: BenchConfig) = state.update { it.copy(config = config) }

    fun runOnce() = run(listOf(state.value.config))

    fun runAllPayloads() = run(PAYLOAD_SIZES.map { state.value.config.copy(payloadSize = it) })

    fun stop() {
        runJob?.cancel()
    }

    private fun run(configs: List<BenchConfig>) {
        if (runJob?.isActive == true) return
        state.update { it.copy(isRunning = true) }
        runJob = viewModelScope.launch {
            try {
                configs.forEach { config ->
                    val result = runBenchmark(config)
                    info { "Benchmark result: $result" }
                    state.update { it.copy(results = it.results.addingAt(0, result)) }
                }
                setStatus("Done")
            } catch (e: CancellationException) {
                setStatus("Stopped")
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                error(e) { "Benchmark failed" }
                setStatus("Failed: ${e.message ?: e::class.simpleName}")
            } finally {
                state.update { it.copy(isRunning = false) }
            }
        }
    }

    private suspend fun runBenchmark(config: BenchConfig): BenchResult {
        val rpc = checkNotNull(featureProvider.getSync<FRpcFeatureApi>()) { "Flipper is not connected" }
        val client = BenchFlipperClient(rpc)
        val link = featureProvider.getSync<FSpeedFeatureApi>()?.getLinkApi()

        if (config.priority != null) {
            checkNotNull(link) { "Transport doesn't support link priority" }
                .requestLinkPriority(config.priority)
        }
        setStatus("Starting application on Flipper")
        client.startApplication()
        delay(LINK_SETTLE_MS)
        val linkInfo = link?.getLinkInfo()

        lastRunId = lastRunId % MAX_RUN_ID + 1
        val runId = lastRunId
        val stats = BenchStats()
        val end = CompletableDeferred<BenchMessage.End>()

        coroutineScope {
            val jobs = listOf(
                // Undispatched, so we are subscribed before Flipper starts to send
                launch(start = CoroutineStart.UNDISPATCHED) { client.collect(runId, stats, end) },
                launch { showProgress(config, stats) }
            )
            try {
                client.sendStart(config, runId)
                // Flipper finishes earlier only if something went wrong
                withTimeoutOrNull(config.durationSec * MS_IN_SECOND) { end.await() }
            } finally {
                withContext(NonCancellable) {
                    withTimeoutOrNull(STOP_TIMEOUT_MS) { client.sendStop() }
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
            end = endMessage
        )
    }

    private suspend fun CoroutineScope.showProgress(config: BenchConfig, stats: BenchStats) {
        while (isActive) {
            delay(PROGRESS_MS)
            val snapshot = stats.snapshot()
            setStatus(
                "Running ${config.payloadSize} B: ${snapshot.bytesPerSecond.toKiloBytes()} kB/s, " +
                    "${snapshot.packets} packets"
            )
        }
    }

    private fun setStatus(status: String) = state.update { it.copy(status = status) }

    companion object {
        val PAYLOAD_SIZES = persistentListOf(128, 244, 400, 512)
    }
}
