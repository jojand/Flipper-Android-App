package com.flipperdevices.bridge.connection.screens.benchmark

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.os.Build
import com.flipperdevices.core.ktx.jre.TimeHelper
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel

private const val NANOS_IN_MS = 1_000_000L
private const val DEFAULT_MTU = 23

internal sealed interface BenchGattEvent {
    val status: Int

    data class MtuChanged(override val status: Int) : BenchGattEvent
    data class ServicesDiscovered(override val status: Int) : BenchGattEvent
    data class DescriptorWritten(override val status: Int) : BenchGattEvent
    data class CharacteristicWritten(override val status: Int) : BenchGattEvent
    data class PhyRead(override val status: Int, val txPhy: Int, val rxPhy: Int) : BenchGattEvent
}

internal class BenchLinkLostException(status: Int) :
    IllegalStateException("Notify link is lost, GATT status $status")

/**
 * Callbacks only put data to unlimited channels, so they never block the Bluetooth thread.
 * Both channels fail when the link is lost.
 */
internal class BenchGattCallback : BluetoothGattCallback(), LogTagProvider {
    override val TAG = "BenchGattCallback"

    val events = Channel<BenchGattEvent>(Channel.UNLIMITED)
    val packets = Channel<BenchPacket>(Channel.UNLIMITED)
    val connected = CompletableDeferred<Unit>()
    val disconnected = CompletableDeferred<Unit>()

    @Volatile
    var mtu = DEFAULT_MTU
        private set

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        info { "Connection state $newState, status $status" }
        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
            connected.complete(Unit)
            return
        }
        val exception = BenchLinkLostException(status)
        connected.completeExceptionally(exception)
        events.close(exception)
        packets.close(exception)
        disconnected.complete(Unit)
    }

    override fun onMtuChanged(gatt: BluetoothGatt, newMtu: Int, status: Int) {
        info { "MTU $newMtu, status $status" }
        if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
        events.trySend(BenchGattEvent.MtuChanged(status))
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        events.trySend(BenchGattEvent.ServicesDiscovered(status))
    }

    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        events.trySend(BenchGattEvent.DescriptorWritten(status))
    }

    override fun onCharacteristicWrite(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        status: Int
    ) {
        events.trySend(BenchGattEvent.CharacteristicWritten(status))
    }

    override fun onPhyRead(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
        events.trySend(BenchGattEvent.PhyRead(status, txPhy, rxPhy))
    }

    override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
        info { "PHY is changed to $txPhy/$rxPhy, status $status" }
    }

    // Without super call, because it calls the deprecated variant and packet is counted twice
    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ) = onPacket(value)

    @Deprecated("Used by Android before 13")
    @Suppress("DEPRECATION")
    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            characteristic.value?.let(::onPacket)
        }
    }

    private fun onPacket(bytes: ByteArray) {
        packets.trySend(BenchPacket(bytes, TimeHelper.getNanoTime() / NANOS_IN_MS))
    }
}
