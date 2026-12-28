package com.flipperdevices.bridge.connection.screens.benchmark

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import com.flipperdevices.core.log.warn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private const val CONNECT_TIMEOUT_MS = 10_000L
private const val DISCONNECT_TIMEOUT_MS = 3000L
private const val DISCOVERY_TIMEOUT_MS = 10_000L
private const val DISCOVERY_ATTEMPTS = 5
private const val DISCOVERY_RETRY_MS = 500L

// Shorter than the time which BenchRunner gives to the stop command
private const val OPERATION_TIMEOUT_MS = 4000L
private const val LINK_SETTLE_MS = 3000L
private const val MAX_MTU = 512
private const val ATT_HEADER_SIZE = 3
private val SERVICE_UUID = UUID.fromString("b5be0001-7c1e-4b1a-9f3d-5a1c0de0b5b5")
private val DATA_UUID = UUID.fromString("b5be0002-7c1e-4b1a-9f3d-5a1c0de0b5b5")
private val COMMAND_UUID = UUID.fromString("b5be0003-7c1e-4b1a-9f3d-5a1c0de0b5b5")
private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/**
 * Owns a single [BluetoothGatt], whoever creates it must call [close].
 * Permissions are checked before the screen is shown.
 */
@SuppressLint("MissingPermission")
internal class BenchGattConnection(
    context: Context,
    device: BluetoothDevice
) : BenchTransport, LogTagProvider {
    override val TAG = "BenchGattConnection"

    private val operationMutex = Mutex()
    private val callback = BenchGattCallback()
    private val gatt = checkNotNull(
        device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    ) { "Bluetooth is not available" }
    private var requestedPriority: FSerialLinkPriority? = null

    suspend fun awaitConnected() {
        checkNotNull(withTimeoutOrNull(CONNECT_TIMEOUT_MS) { callback.connected.await() }) {
            "Connection timed out"
        }
    }

    suspend fun prepare(priority: FSerialLinkPriority?) {
        execute<BenchGattEvent.MtuChanged>("MTU request") { gatt.requestMtu(MAX_MTU) }
            .requireSuccess("MTU request")
        discoverServices()
        subscribe()
        if (priority != null) {
            val gattPriority = when (priority) {
                FSerialLinkPriority.BALANCED -> BluetoothGatt.CONNECTION_PRIORITY_BALANCED
                FSerialLinkPriority.HIGH -> BluetoothGatt.CONNECTION_PRIORITY_HIGH
            }
            check(gatt.requestConnectionPriority(gattPriority)) { "Priority $priority is rejected by Android" }
            requestedPriority = priority
        }
        info { "Requested priority: $priority, wait until link is settled" }
        delay(LINK_SETTLE_MS)
    }

    override fun packets(): Flow<BenchPacket> = callback.packets.receiveAsFlow()

    override suspend fun getLinkInfo(): FSerialLinkInfo {
        val phy = runCatching {
            execute<BenchGattEvent.PhyRead>("PHY read") {
                gatt.readPhy()
                true
            }.also { it.requireSuccess("PHY read") }
        }.onFailure { warn { "PHY is unknown: ${it.message}" } }.getOrNull()
        return FSerialLinkInfo(
            mtu = callback.mtu,
            txPhy = phy?.txPhy?.toPhyName(),
            rxPhy = phy?.rxPhy?.toPhyName(),
            requestedPriority = requestedPriority
        ).also { info { "Link: $it" } }
    }

    override suspend fun sendStart(config: BenchConfig, runId: Int) {
        val maxPayload = callback.mtu - ATT_HEADER_SIZE
        check(config.payloadSize <= maxPayload) { "Payload doesn't fit MTU ${callback.mtu}" }
        sendCommand("Start command", BenchProtocol.encodeStart(config, runId))
        info { "Run $runId is started" }
    }

    override suspend fun sendStop() {
        runCatching { sendCommand("Stop command", BenchProtocol.encodeStop()) }
            .onFailure { warn { "Stop is not delivered: ${it.message}" } }
    }

    /**
     * Must be called exactly once. Never throws, because it is a part of the cleanup.
     */
    suspend fun close() = withContext(NonCancellable) {
        runCatching {
            gatt.disconnect()
            // There is no callback if connection was never established
            if (callback.connected.isCompleted) {
                withTimeoutOrNull(DISCONNECT_TIMEOUT_MS) { callback.disconnected.await() }
                    ?: warn { "No disconnect callback" }
            }
        }.onFailure { warn { "Failed to disconnect: $it" } }
        runCatching { gatt.close() }.onFailure { warn { "Failed to close: $it" } }
        info { "Gatt is closed" }
    }

    /**
     * Android may report an incomplete list of services right after connection
     * and keep it in the cache, which can be cleared only by a hidden method.
     */
    private suspend fun discoverServices() {
        repeat(DISCOVERY_ATTEMPTS) { attempt ->
            val event = execute<BenchGattEvent.ServicesDiscovered>("Discovery", DISCOVERY_TIMEOUT_MS) {
                gatt.discoverServices()
            }
            if (gatt.getService(SERVICE_UUID) != null) return
            warn { "No bt_bench service, status ${event.status}, found ${gatt.services.size}, attempt $attempt" }
            runCatching { gatt.javaClass.getMethod("refresh").invoke(gatt) }
                .onFailure { warn { "Can't clear the cache of services: $it" } }
            delay(DISCOVERY_RETRY_MS)
        }
        error("Flipper has no bt_bench service")
    }

    private suspend fun subscribe() {
        val data = gatt.getBenchCharacteristic(DATA_UUID)
        val cccd = checkNotNull(data.getDescriptor(CCCD_UUID)) { "Data characteristic has no CCCD" }
        check(gatt.setCharacteristicNotification(data, true)) { "Can't enable notifications" }
        execute<BenchGattEvent.DescriptorWritten>("Subscription") {
            gatt.writeCompat(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }.requireSuccess("Subscription")
        info { "Subscribed" }
    }

    private suspend fun sendCommand(name: String, bytes: ByteArray) {
        val command = gatt.getBenchCharacteristic(COMMAND_UUID)
        execute<BenchGattEvent.CharacteristicWritten>(name) { gatt.writeCompat(command, bytes) }
            .requireSuccess(name)
    }

    /**
     * Android accepts only one operation at a time. It can't be cancelled, otherwise the next one,
     * for example stop command, is going to be rejected.
     */
    private suspend inline fun <reified T : BenchGattEvent> execute(
        name: String,
        timeoutMs: Long = OPERATION_TIMEOUT_MS,
        noinline start: () -> Boolean
    ): T = withContext(NonCancellable) {
        operationMutex.withLock {
            // Skip late and unsolicited events, fail if link is already lost
            do {
                val stale = callback.events.tryReceive()
                stale.exceptionOrNull()?.let { throw it }
            } while (stale.isSuccess)
            check(start()) { "$name is rejected by Android" }
            checkNotNull(
                withTimeoutOrNull(timeoutMs) {
                    callback.events.receiveAsFlow().filterIsInstance<T>().first()
                }
            ) { "$name timed out" }
        }
    }
}

private fun BenchGattEvent.requireSuccess(name: String) =
    check(status == BluetoothGatt.GATT_SUCCESS) { "$name failed with GATT status $status" }

private fun BluetoothGatt.getBenchCharacteristic(uuid: UUID): BluetoothGattCharacteristic =
    checkNotNull(getService(SERVICE_UUID)?.getCharacteristic(uuid)) { "No characteristic $uuid" }

// The same names as RPC link reports
private fun Int.toPhyName(): String = when (this) {
    BluetoothDevice.PHY_LE_1M -> "PHY_LE_1M"
    BluetoothDevice.PHY_LE_2M -> "PHY_LE_2M"
    BluetoothDevice.PHY_LE_CODED -> "PHY_LE_CODED"
    else -> toString()
}

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
private fun BluetoothGatt.writeCompat(characteristic: BluetoothGattCharacteristic, bytes: ByteArray): Boolean {
    val writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return writeCharacteristic(characteristic, bytes, writeType) == BluetoothStatusCodes.SUCCESS
    }
    characteristic.writeType = writeType
    characteristic.value = bytes
    return writeCharacteristic(characteristic)
}

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
private fun BluetoothGatt.writeCompat(descriptor: BluetoothGattDescriptor, bytes: ByteArray): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return writeDescriptor(descriptor, bytes) == BluetoothStatusCodes.SUCCESS
    }
    descriptor.value = bytes
    return writeDescriptor(descriptor)
}
