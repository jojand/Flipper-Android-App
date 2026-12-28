package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.config.api.FDevicePersistedStorage
import com.flipperdevices.bridge.connection.config.api.model.FDeviceBaseModel
import com.flipperdevices.bridge.connection.feature.provider.api.FFeatureProvider
import com.flipperdevices.bridge.connection.feature.provider.api.getSync
import com.flipperdevices.bridge.connection.feature.rpc.api.FRpcFeatureApi
import com.flipperdevices.bridge.connection.orchestrator.api.FDeviceOrchestrator
import com.flipperdevices.bridge.connection.orchestrator.api.model.FDeviceConnectStatus
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.error
import com.flipperdevices.core.log.info
import com.flipperdevices.core.log.warn
import com.flipperdevices.subghzstream.link.BenchAppRefusedException
import com.flipperdevices.subghzstream.link.BenchDeviceName
import com.flipperdevices.subghzstream.link.BenchNotifyLink
import com.flipperdevices.subghzstream.link.BenchTransport
import com.flipperdevices.subghzstream.link.startNotifyBenchApp
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val DISCONNECT_TIMEOUT_MS = 10_000L
private const val PROFILE_RESTORE_MS = 3000L

// If phone never connected to bt_bench, it restores the normal profile only after 60 seconds
private const val RECONNECT_ATTEMPTS = 4
private const val RECONNECT_RETRY_MS = 2000L
private const val CONNECT_CALL_TIMEOUT_MS = 10_000L
private const val CONNECT_BEGIN_TIMEOUT_MS = 2000L
private const val CONNECT_TIMEOUT_MS = 40_000L
private const val STORAGE_TIMEOUT_MS = 2000L

/**
 * Replaces the normal connection with [BenchNotifyLink] and always brings the normal one back
 */
class BenchNotifySession @Inject constructor(
    private val featureProvider: FFeatureProvider,
    private val orchestrator: FDeviceOrchestrator,
    private val persistedStorage: FDevicePersistedStorage,
    private val notifyLink: BenchNotifyLink
) : LogTagProvider {
    override val TAG = "BenchNotifySession"

    suspend fun use(
        priority: FSerialLinkPriority?,
        onStatus: (String) -> Unit,
        block: suspend (BenchTransport) -> Unit
    ) {
        check(notifyLink.isSupported) { "Notify link is not supported on this platform" }
        val rpc = checkNotNull(featureProvider.getSync<FRpcFeatureApi>()) { "Flipper is not connected" }
        val device = checkNotNull(orchestrator.getConnected()?.device) { "Flipper is not connected" }

        onStatus("Starting application on Flipper")
        var isAppRefused = false
        var isReconnected = true
        try {
            rpc.startNotifyBenchApp()
            onStatus("Disconnecting from the normal profile")
            checkNotNull(withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) { orchestrator.disconnectCurrent() }) {
                "Can't disconnect from the normal profile"
            }
            notifyLink.withConnection(BenchDeviceName.getFlipperName(device), priority, onStatus, block)
        } catch (e: BenchAppRefusedException) {
            isAppRefused = true
            throw e
        } finally {
            if (!isAppRefused) {
                withContext(NonCancellable) { isReconnected = reconnect(device, onStatus) }
            }
        }
        check(isReconnected) { "Runs are finished, but Flipper is not connected back" }
    }

    /**
     * Works even if view model is already destroyed. Never throws to not hide the original error.
     */
    private suspend fun reconnect(device: FDeviceBaseModel, onStatus: (String) -> Unit): Boolean {
        onStatus("Waiting for the normal profile")
        delay(PROFILE_RESTORE_MS)
        repeat(RECONNECT_ATTEMPTS) { attempt ->
            if (orchestrator.getConnected() != null) return true
            if (!isStillSelected(device)) {
                info { "Another device is selected, don't reconnect" }
                return true
            }
            info { "Reconnect to ${device.humanReadableName}, attempt $attempt" }
            onStatus("Reconnecting to ${device.humanReadableName}, it may take a minute")
            runCatching {
                withTimeoutOrNull(CONNECT_CALL_TIMEOUT_MS) { orchestrator.connect(device) }
            }.onFailure { error(it) { "Failed to request the connection" } }
            if (awaitConnected()) {
                info { "Normal connection is restored" }
                return true
            }
            warn { "Reconnect attempt $attempt failed" }
            delay(RECONNECT_RETRY_MS)
        }
        error { "Normal connection is not restored" }
        return false
    }

    private suspend fun awaitConnected(): Boolean {
        val state = orchestrator.getState()
        // Connection begins asynchronously, until then the state belongs to the previous one
        withTimeoutOrNull(CONNECT_BEGIN_TIMEOUT_MS) {
            state.first { it is FDeviceConnectStatus.Connecting || it.isAlive() }
        }
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            state.first { it is FDeviceConnectStatus.Disconnected || it.isAlive() }
        }
        return state.value.isAlive()
    }

    private suspend fun isStillSelected(device: FDeviceBaseModel): Boolean {
        // List distinguishes the timeout from the case when nothing is selected
        val selectedIds = withTimeoutOrNull(STORAGE_TIMEOUT_MS) {
            listOf(persistedStorage.getCurrentDevice().first()?.uniqueId)
        } ?: return true
        return device.uniqueId in selectedIds
    }

    private fun FDeviceOrchestrator.getConnected() = getState().value
        .takeIf { it.isAlive() } as? FDeviceConnectStatus.Connected

    // Last update may be lost on disconnect, then state remains Connected with a cancelled scope
    private fun FDeviceConnectStatus.isAlive() = this is FDeviceConnectStatus.Connected && scope.isActive
}
