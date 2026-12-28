package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.feature.provider.api.FFeatureProvider
import com.flipperdevices.bridge.connection.feature.provider.api.getSync
import com.flipperdevices.bridge.connection.feature.rpc.api.FRpcFeatureApi
import com.flipperdevices.bridge.connection.feature.serialspeed.api.FSpeedFeatureApi
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.error
import com.flipperdevices.core.log.info
import com.flipperdevices.core.ui.lifecycle.DecomposeViewModel
import com.flipperdevices.subghzstream.link.BenchAppInstaller
import com.flipperdevices.subghzstream.link.BenchAppStatus
import com.flipperdevices.subghzstream.link.BenchTransport
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// New connection parameters are applied asynchronously and Android has no callback for them
private const val LINK_SETTLE_MS = 3000L
private const val MAX_RUN_ID = 0xFFFF

class BenchmarkViewModel @Inject constructor(
    private val featureProvider: FFeatureProvider,
    private val notifySession: BenchNotifySession,
    private val appInstaller: BenchAppInstaller,
    private val captureStorage: BenchCaptureStorage
) : DecomposeViewModel(), LogTagProvider {
    override val TAG = "BenchmarkViewModel"

    private val state = MutableStateFlow(BenchmarkState())
    private var runJob: Job? = null
    private var lastRunId = 0

    init {
        appInstaller.getStatus()
            .onEach { appStatus -> state.update { it.copy(appStatus = appStatus) } }
            .launchIn(viewModelScope)
    }

    fun getState() = state.asStateFlow()

    fun onConfigChange(config: BenchConfig) = state.update { it.copy(config = config) }

    fun install() = launchExclusive {
        appInstaller.install(::setStatus)
        state.update { it.copy(appStatus = BenchAppStatus.UP_TO_DATE) }
    }

    fun runOnce() {
        val config = state.value.config
        launchExclusive { runAll(listOf(config)) }
    }

    fun runAllPayloads() {
        val config = state.value.config
        launchExclusive { runAll(config.linkType.payloadSizes.map { config.copy(payloadSize = it) }) }
    }

    fun stop() {
        runJob?.cancel()
    }

    private fun launchExclusive(block: suspend () -> Unit) {
        // Stopped job is not active, but it may still restore the connection
        if (runJob?.isCompleted == false) return
        state.update { it.copy(isRunning = true) }
        runJob = viewModelScope.launch {
            try {
                block()
                setStatus("Done")
            } catch (e: CancellationException) {
                setStatus("Stopped")
                throw e
                // RPC errors are not inherited from Exception
            } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
                error(e) { "Benchmark failed" }
                setStatus("Failed: ${e.message ?: e::class.simpleName}")
            } finally {
                state.update { it.copy(isRunning = false) }
            }
        }
    }

    private suspend fun runAll(configs: List<BenchConfig>) {
        val first = configs.first()
        when (first.linkType) {
            BenchLinkType.RPC -> configs.forEach { runOverRpc(it) }
            BenchLinkType.NOTIFY -> notifySession.use(first.priority, ::setStatus) { transport ->
                configs.forEach { measure(transport, it) }
            }
        }
    }

    private suspend fun runOverRpc(config: BenchConfig) {
        val rpc = checkNotNull(featureProvider.getSync<FRpcFeatureApi>()) { "Flipper is not connected" }
        val link = featureProvider.getSync<FSpeedFeatureApi>()?.getLinkApi()
        val client = BenchFlipperClient(rpc, link)

        if (config.priority != null) {
            checkNotNull(link) { "Transport doesn't support link priority" }
                .requestLinkPriority(config.priority)
        }
        setStatus("Starting application on Flipper")
        client.startApplication()
        delay(LINK_SETTLE_MS)
        measure(client, config)
    }

    private suspend fun measure(transport: BenchTransport, config: BenchConfig) {
        lastRunId = lastRunId % MAX_RUN_ID + 1
        val runner = BenchRunner(transport, captureStorage) { snapshot ->
            setStatus(
                "Running ${config.payloadSize} B: ${snapshot.bytesPerSecond.toKiloBytes()} kB/s, " +
                    "${snapshot.packets} packets"
            )
        }
        val result = runner.run(config, lastRunId)
        info { "Benchmark result: $result, passed=${result.isPassed}" }
        state.update { it.copy(results = it.results.addingAt(0, result)) }
    }

    private fun setStatus(status: String) = state.update { it.copy(status = status) }
}
