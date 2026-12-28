package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import kotlinx.coroutines.flow.Flow

/**
 * @param arrivalMs monotonic time when the message was received by the phone
 */
class BenchPacket(val bytes: ByteArray, val arrivalMs: Long)

/**
 * Carries messages of [BenchProtocol] between the phone and bt_bench
 */
interface BenchTransport {
    /**
     * Fails if the link is lost, otherwise never ends
     */
    fun packets(): Flow<BenchPacket>

    suspend fun getLinkInfo(): FSerialLinkInfo?

    suspend fun sendStart(config: BenchConfig, runId: Int)

    /**
     * Never throws, because it is a part of the cleanup
     */
    suspend fun sendStop()
}
