package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.config.api.model.FDeviceBaseModel
import com.flipperdevices.bridge.connection.config.api.model.FDeviceFlipperZeroBleModel
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority

/**
 * Connection to the Bluetooth profile of bt_bench, which sends data as notifications
 */
interface BenchNotifyLink {
    val isSupported: Boolean

    /**
     * Finds Flipper, connects to it and closes the connection when [block] is finished in any way
     *
     * @param flipperName null if any Flipper with running bt_bench is fine
     * @param priority null means that nothing is requested
     */
    suspend fun <T> withConnection(
        flipperName: String?,
        priority: FSerialLinkPriority?,
        onStatus: (String) -> Unit,
        block: suspend (BenchTransport) -> T
    ): T
}

object BenchDeviceName {
    private const val BENCH_PREFIX = "Bench "
    private const val FLIPPER_PREFIX = "Flipper "

    /**
     * @return null if name is unknown, in that case address is stored instead of it
     */
    fun getFlipperName(device: FDeviceBaseModel): String? = (device as? FDeviceFlipperZeroBleModel)
        ?.takeIf { it.name != it.address }
        ?.name
        ?.removePrefix(FLIPPER_PREFIX)
        ?.trim()
        ?.ifEmpty { null }

    fun isMatched(advertisedName: String?, flipperName: String?): Boolean {
        if (advertisedName == null || !advertisedName.startsWith(BENCH_PREFIX)) return false
        return flipperName == null || advertisedName.removePrefix(BENCH_PREFIX).trim() == flipperName
    }
}
