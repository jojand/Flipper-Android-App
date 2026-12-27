package com.flipperdevices.bridge.connection.transport.ble.impl.serial

import android.annotation.SuppressLint
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkApi
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import kotlinx.coroutines.withTimeoutOrNull
import no.nordicsemi.android.kotlin.ble.client.main.callback.ClientBleGatt
import no.nordicsemi.android.kotlin.ble.core.data.BleGattConnectionPriority

private const val READ_PHY_TIMEOUT_MS = 2000L

/**
 * Permission is already checked in BleDeviceConnectionApiImpl, there is no client without it
 */
@SuppressLint("MissingPermission")
class FSerialLinkApiImpl(
    private val client: ClientBleGatt
) : FSerialLinkApi, LogTagProvider {
    override val TAG = "FSerialLinkApi"

    @Volatile
    private var requestedPriority: FSerialLinkPriority? = null

    override fun requestLinkPriority(priority: FSerialLinkPriority) {
        info { "Request link priority $priority" }
        client.requestConnectionPriority(
            when (priority) {
                FSerialLinkPriority.BALANCED -> BleGattConnectionPriority.BALANCED
                FSerialLinkPriority.HIGH -> BleGattConnectionPriority.HIGH
            }
        )
        requestedPriority = priority
    }

    override suspend fun getLinkInfo(): FSerialLinkInfo {
        val phy = withTimeoutOrNull(READ_PHY_TIMEOUT_MS) { client.readPhy() }
        return FSerialLinkInfo(
            mtu = client.mtu.value,
            txPhy = phy?.txPhy?.name,
            rxPhy = phy?.rxPhy?.name,
            requestedPriority = requestedPriority
        )
    }
}
