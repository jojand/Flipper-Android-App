package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.feature.rpc.api.FRpcFeatureApi
import com.flipperdevices.bridge.connection.feature.rpc.model.FlipperRequestPriority
import com.flipperdevices.bridge.connection.feature.rpc.model.wrapToRequest
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkApi
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import com.flipperdevices.core.ktx.jre.TimeHelper
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import com.flipperdevices.protobuf.Main
import com.flipperdevices.protobuf.app.DataExchangeRequest
import com.flipperdevices.subghzstream.link.BENCH_APP_PATH
import com.flipperdevices.subghzstream.link.BenchPacket
import com.flipperdevices.subghzstream.link.BenchProtocol
import com.flipperdevices.subghzstream.link.BenchStart
import com.flipperdevices.subghzstream.link.BenchTransport
import com.flipperdevices.subghzstream.link.requestBenchAppStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import okio.ByteString.Companion.toByteString

private const val APP_ARGS_RPC = "RPC"
private const val START_ATTEMPTS = 15
private const val START_RETRY_MS = 300L
private const val NANOS_IN_MS = 1_000_000L

/**
 * Talks to the bt_bench Flipper application over RPC
 */
class BenchFlipperClient(
    private val rpc: FRpcFeatureApi,
    private val link: FSerialLinkApi? = null
) : BenchTransport, LogTagProvider {
    override val TAG = "BenchFlipperClient"

    override fun packets(): Flow<BenchPacket> = rpc.notificationFlow().mapNotNull { main ->
        val arrivalMs = TimeHelper.getNanoTime() / NANOS_IN_MS
        main.app_data_exchange_request?.data_?.let { BenchPacket(it.toByteArray(), arrivalMs) }
    }

    override suspend fun getLinkInfo(): FSerialLinkInfo? = link?.getLinkInfo()

    suspend fun startApplication() {
        rpc.requestBenchAppStart(APP_ARGS_RPC).onFailure {
            // It fails if application is already running, which is fine.
            // If another one is running then start command is going to fail.
            info { "Application is not started: $it" }
        }
    }

    override suspend fun sendStart(start: BenchStart) {
        val command = BenchProtocol.encodeStart(start)
        var lastError: Throwable? = null
        repeat(START_ATTEMPTS) {
            lastError = exchange(command).exceptionOrNull() ?: return
            delay(START_RETRY_MS)
        }
        throw IllegalStateException("bt_bench doesn't respond, is it in $BENCH_APP_PATH?", lastError)
    }

    override suspend fun sendStop() {
        exchange(BenchProtocol.encodeStop()).onFailure { info { "Stop is not delivered: $it" } }
    }

    private suspend fun exchange(bytes: ByteArray): Result<Main> {
        return rpc.requestOnce(
            Main(
                app_data_exchange_request = DataExchangeRequest(bytes.toByteString())
            ).wrapToRequest(FlipperRequestPriority.RIGHT_NOW)
        )
    }
}
