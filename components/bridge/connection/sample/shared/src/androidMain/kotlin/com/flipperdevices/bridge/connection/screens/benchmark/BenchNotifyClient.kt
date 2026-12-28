package com.flipperdevices.bridge.connection.screens.benchmark

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.core.di.AppGraph
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import com.flipperdevices.core.log.warn
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private const val SCAN_TIMEOUT_MS = 20_000L
private const val CONNECT_ATTEMPTS = 3
private const val CONNECT_RETRY_MS = 1000L

/**
 * Uses Android API directly, because Nordic library keeps only 10 packets and drops the oldest
 */
@SingleIn(AppGraph::class)
@SuppressLint("MissingPermission")
@ContributesBinding(AppGraph::class, binding<BenchNotifyLink>())
class BenchNotifyClient @Inject constructor(
    private val context: Context
) : BenchNotifyLink, LogTagProvider {
    override val TAG = "BenchNotifyClient"

    // Cleanup of a destroyed screen may overlap with the next run
    private val connectionMutex = Mutex()

    override val isSupported = true

    override suspend fun <T> withConnection(
        flipperName: String?,
        priority: FSerialLinkPriority?,
        onStatus: (String) -> Unit,
        block: suspend (BenchTransport) -> T
    ): T = connectionMutex.withLock {
        onStatus("Searching for Bench ${flipperName.orEmpty()}")
        val device = withTimeoutOrNull(SCAN_TIMEOUT_MS) { scan(flipperName).first() }
        checkNotNull(device) { "Bench ${flipperName.orEmpty()} is not found, is bt_bench up to date?" }

        onStatus("Connecting to bt_bench")
        val connection = connect(device)
        try {
            connection.prepare(priority)
            block(connection)
        } finally {
            connection.close()
        }
    }

    private suspend fun connect(device: BluetoothDevice): BenchGattConnection {
        var lastError: Throwable? = null
        repeat(CONNECT_ATTEMPTS) { attempt ->
            val connection = BenchGattConnection(context, device)
            val error = runCatching { connection.awaitConnected() }.exceptionOrNull() ?: return connection
            connection.close()
            currentCoroutineContext().ensureActive()
            warn { "Connection attempt $attempt failed: ${error.message}" }
            lastError = error
            delay(CONNECT_RETRY_MS)
        }
        throw IllegalStateException("Can't connect to bt_bench", lastError)
    }

    private fun scan(flipperName: String?): Flow<BluetoothDevice> = callbackFlow {
        val scanner = checkNotNull(
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        ) { "Bluetooth is turned off" }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                // Name from the packet goes first, the name of device may be cached
                val name = result.scanRecord?.deviceName ?: result.device.name
                if (BenchDeviceName.isMatched(name, flipperName)) {
                    info { "Found $name, rssi ${result.rssi}" }
                    trySend(result.device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("Scan failed with code $errorCode"))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        awaitClose {
            runCatching { scanner.stopScan(callback) }.onFailure { warn { "Failed to stop scan: $it" } }
        }
    }
}
