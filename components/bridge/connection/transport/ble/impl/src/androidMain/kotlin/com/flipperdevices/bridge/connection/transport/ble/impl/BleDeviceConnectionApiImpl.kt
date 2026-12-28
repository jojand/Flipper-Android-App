package com.flipperdevices.bridge.connection.transport.ble.impl

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import com.flipperdevices.bridge.connection.transport.ble.api.BleDeviceConnectionApi
import com.flipperdevices.bridge.connection.transport.ble.api.FBleApi
import com.flipperdevices.bridge.connection.transport.ble.api.FBleDeviceConnectionConfig
import com.flipperdevices.bridge.connection.transport.ble.impl.api.FBleApiImpl
import com.flipperdevices.bridge.connection.transport.ble.impl.api.FBleApiWithSerialFactory
import com.flipperdevices.bridge.connection.transport.ble.impl.model.BLEConnectionPermissionException
import com.flipperdevices.bridge.connection.transport.ble.impl.model.FailedConnectToDeviceException
import com.flipperdevices.bridge.connection.transport.ble.impl.utils.BLEConnectionDeviceHelper
import com.flipperdevices.bridge.connection.transport.ble.impl.utils.BleConstants
import com.flipperdevices.bridge.connection.transport.common.api.FInternalTransportConnectionStatus
import com.flipperdevices.bridge.connection.transport.common.api.FTransportConnectionStatusListener
import com.flipperdevices.core.log.info
import com.flipperdevices.core.log.warn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import no.nordicsemi.android.kotlin.ble.client.main.callback.ClientBleGatt

class BleDeviceConnectionApiImpl(
    private val context: Context,
    private val bleApiWithSerialFactory: FBleApiWithSerialFactory,
    private val connectionHelper: BLEConnectionDeviceHelper
) : BleDeviceConnectionApi {

    override suspend fun connect(
        scope: CoroutineScope,
        config: FBleDeviceConnectionConfig,
        listener: FTransportConnectionStatusListener
    ): Result<FBleApi> = runCatching {
        return@runCatching connectUnsafe(scope, config, listener)
    }

    private suspend fun connectUnsafe(
        scope: CoroutineScope,
        config: FBleDeviceConnectionConfig,
        listener: FTransportConnectionStatusListener
    ): FBleApi {
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            throw BLEConnectionPermissionException()
        }
        listener.onStatusUpdate(FInternalTransportConnectionStatus.Connecting)
        info { "Finding device with ${BleConstants.CONNECT_TIME_MS} timeout..." }
        val device = withTimeout(BleConstants.CONNECT_TIME_MS) {
            connectionHelper.acceleratedBleConnect(
                context = context,
                macAddress = config.macAddress,
                scope = scope
            )
        }
        info { "Find device" }
        if (!device.isConnected) {
            info { "Device failed to connect, so throw exception" }
            throw FailedConnectToDeviceException()
        }
        listener.onStatusUpdate(FInternalTransportConnectionStatus.Pairing)

        info { "Wait for bonding ${BleConstants.PAIR_TIME_MS}" }
        withTimeout(BleConstants.PAIR_TIME_MS) {
            device.waitForBonding()
        }
        info { "Bonding completed!" }

        device.requestMtu(BleConstants.MAX_MTU)
        discoverServices(device)

        val serialConfig = config.serialConfig
        return if (serialConfig == null) {
            FBleApiImpl(
                scope = scope,
                client = device,
                statusListener = listener,
                metaInfoGattMap = config.metaInfoGattMap
            ).also { it.listenConnectionState() }
        } else {
            bleApiWithSerialFactory.build(
                deviceScope = scope,
                scope = scope,
                serialConfig = serialConfig,
                metaInfoGattMap = config.metaInfoGattMap,
                client = device,
                statusListener = listener
            )
        }
    }

    /**
     * Android discovers services on its own right after connection. If Flipper sends an indication
     * at that moment, Android aborts the discovery and then reports an empty list of services
     * until the cache is cleared.
     */
    @SuppressLint("MissingPermission")
    private suspend fun discoverServices(device: ClientBleGatt) {
        repeat(BleConstants.DISCOVER_SERVICES_ATTEMPTS) { attempt ->
            if (device.discoverServices().services.isNotEmpty()) return
            warn { "Service list is empty, clear cache and retry. Attempt: $attempt" }
            device.clearServicesCache()
            delay(BleConstants.DISCOVER_SERVICES_RETRY_MS)
        }
        device.discoverServices()
    }
}
