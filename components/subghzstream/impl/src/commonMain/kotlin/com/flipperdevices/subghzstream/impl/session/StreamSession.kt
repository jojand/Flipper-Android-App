package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.bridge.connection.config.api.model.FDeviceBaseModel
import com.flipperdevices.bridge.connection.orchestrator.api.FDeviceOrchestrator
import com.flipperdevices.bridge.connection.orchestrator.api.model.FDeviceConnectStatus
import com.flipperdevices.bridge.connection.service.api.FConnectionService
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.bridge.synchronization.api.SynchronizationApi
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.error
import com.flipperdevices.core.log.info
import com.flipperdevices.subghzstream.link.BenchAppRefusedException
import com.flipperdevices.subghzstream.link.BenchDeviceName
import com.flipperdevices.subghzstream.link.BenchNotifyLink
import com.flipperdevices.subghzstream.link.BenchTransport
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import kotlin.time.TimeSource

private const val DISCONNECT_TIMEOUT_MS = 10_000L
private const val PROFILE_RESTORE_MS = 3000L
private const val MAX_RUN_ID = 0xFFFF

private class StreamRefusedException(val error: StreamError) : IllegalStateException()

/**
 * Replaces the normal connection with the one of bt_bench, receives a stream and brings the normal one back
 */
class StreamSession @Inject constructor(
    private val permissionChecker: StreamPermissionChecker,
    private val launcher: StreamAppLauncher,
    private val orchestrator: FDeviceOrchestrator,
    private val connectionService: FConnectionService,
    private val synchronizationApi: SynchronizationApi,
    private val notifyLink: BenchNotifyLink
) : LogTagProvider {
    override val TAG = "StreamSession"

    internal var timeSource: TimeSource = TimeSource.Monotonic

    /**
     * Must not be cancelled, complete [stop] instead. It works at any moment.
     *
     * @return the last state, it isn't passed to [onState]
     */
    suspend fun run(stop: Deferred<Unit>, onState: (StreamState) -> Unit): StreamState = try {
        val device = checkReady()
        if (install(stop, onState)) {
            // Synchronization may have been started in the meantime
            checkReady()
            runOnFlipper(device, stop, onState)
        } else {
            StreamState.Idle
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: StreamRefusedException) {
        info { "Stream is not started: ${e.error}" }
        StreamState.Failed(e.error)
    } catch (e: BenchAppRefusedException) {
        error(e) { "Application is not started" }
        StreamState.Failed(StreamError.AppRefused)
        // RPC errors are not inherited from Exception
    } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
        error(e) { "Stream failed" }
        StreamState.Failed(StreamError.Other(e.message ?: e::class.simpleName.orEmpty()))
    }

    private fun checkReady(): FDeviceBaseModel {
        val connected = orchestrator.getState().value as? FDeviceConnectStatus.Connected
        val refusal = when {
            !permissionChecker.isGranted() -> StreamError.NoPermission
            connected == null || !connected.isAlive() -> StreamError.NotConnected
            synchronizationApi.isSynchronizationRunning() -> StreamError.Synchronizing
            else -> return connected.device
        }
        throw StreamRefusedException(refusal)
    }

    /**
     * @return false if it was stopped, nothing has to be restored in that case
     */
    private suspend fun install(stop: Deferred<Unit>, onState: (StreamState) -> Unit): Boolean = coroutineScope {
        onState(StreamState.Preparing(StreamPreparation.INSTALLING))
        val installation = async { launcher.install() }
        val isInstalled = select {
            stop.onAwait { false }
            installation.onAwait { true }
        }
        if (!isInstalled) installation.cancel()
        isInstalled
    }

    /**
     * From now on application on Flipper is running, so [stop] doesn't interrupt the preparation:
     * without our connection Flipper would restore the normal profile only after a minute
     */
    private suspend fun runOnFlipper(
        device: FDeviceBaseModel,
        stop: Deferred<Unit>,
        onState: (StreamState) -> Unit
    ): StreamState = withContext(NonCancellable) {
        var isAppRefused = false
        try {
            onState(StreamState.Preparing(StreamPreparation.STARTING))
            launcher.start()
            connectionService.disconnect(force = true)
            awaitDisconnected()
            onState(StreamState.Preparing(StreamPreparation.CONNECTING))
            notifyLink.withConnection(
                flipperName = BenchDeviceName.getFlipperName(device),
                priority = FSerialLinkPriority.HIGH,
                onStatus = {}
            ) { transport -> receive(transport, stop, onState) }
        } catch (e: BenchAppRefusedException) {
            isAppRefused = true
            throw e
        } finally {
            if (!isAppRefused) {
                onState(StreamState.Finishing)
                delay(PROFILE_RESTORE_MS)
                info { "Restore the normal connection" }
                connectionService.forceReconnect()
            }
        }
    }

    private suspend fun awaitDisconnected() {
        checkNotNull(
            withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) {
                orchestrator.getState().first {
                    // Last update may be lost on disconnect, then state remains Connected with a cancelled scope
                    it is FDeviceConnectStatus.Disconnected || (it is FDeviceConnectStatus.Connected && !it.isAlive())
                }
            }
        ) { "Can't disconnect from the normal profile" }
    }

    /**
     * Stops also when somebody else asks for the normal connection, otherwise both would compete
     */
    private suspend fun receive(
        transport: BenchTransport,
        stop: Deferred<Unit>,
        onState: (StreamState) -> Unit
    ): StreamState = coroutineScope {
        val anyStop = CompletableDeferred<Unit>()
        val watchers = listOf(
            launch {
                stop.await()
                anyStop.complete(Unit)
            },
            launch {
                orchestrator.getState().first {
                    it is FDeviceConnectStatus.Connecting || (it is FDeviceConnectStatus.Connected && it.isAlive())
                }
                info { "Normal connection is requested, stop the stream" }
                anyStop.complete(Unit)
            }
        )
        try {
            if (stop.isCompleted) {
                StreamState.Idle
            } else {
                StreamReceiver(transport, Random.nextInt(1, MAX_RUN_ID), timeSource, onState).receive(anyStop)
            }
        } finally {
            watchers.forEach { it.cancel() }
        }
    }

    private fun FDeviceConnectStatus.Connected.isAlive() = scope.isActive
}
