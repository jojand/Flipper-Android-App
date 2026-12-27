package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.feature.rpc.api.FRpcFeatureApi
import com.flipperdevices.bridge.connection.feature.rpc.model.FlipperRequestPriority
import com.flipperdevices.bridge.connection.feature.rpc.model.wrapToRequest
import com.flipperdevices.core.ktx.jre.TimeHelper
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import com.flipperdevices.protobuf.Main
import com.flipperdevices.protobuf.app.DataExchangeRequest
import com.flipperdevices.protobuf.app.StartRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import okio.ByteString.Companion.toByteString

private const val APP_PATH = "/ext/apps/Bluetooth/bt_bench.fap"
private const val APP_ARGS = "RPC"
private const val START_ATTEMPTS = 15
private const val START_RETRY_MS = 300L
private const val NANOS_IN_MS = 1_000_000L

/**
 * Talks to the bt_bench Flipper application
 */
class BenchFlipperClient(
    private val rpc: FRpcFeatureApi
) : LogTagProvider {
    override val TAG = "BenchFlipperClient"

    suspend fun startApplication() {
        rpc.requestOnce(
            Main(
                app_start_request = StartRequest(name = APP_PATH, args = APP_ARGS)
            ).wrapToRequest(FlipperRequestPriority.FOREGROUND)
        ).onFailure {
            // It fails if application is already running, which is fine.
            // If another one is running then start command is going to fail.
            info { "Application is not started: $it" }
        }
    }

    suspend fun sendStart(config: BenchConfig, runId: Int) {
        val command = BenchProtocol.encodeStart(
            runId = runId,
            payloadSize = config.payloadSize,
            rate = 0,
            radio = config.radio,
            replay = config.replay
        )
        var lastError: Throwable? = null
        repeat(START_ATTEMPTS) {
            lastError = exchange(command).exceptionOrNull() ?: return
            delay(START_RETRY_MS)
        }
        throw IllegalStateException("bt_bench doesn't respond, is it in $APP_PATH?", lastError)
    }

    suspend fun sendStop(): Result<Main> = exchange(BenchProtocol.encodeStop())

    private suspend fun exchange(bytes: ByteArray): Result<Main> {
        return rpc.requestOnce(
            Main(
                app_data_exchange_request = DataExchangeRequest(bytes.toByteString())
            ).wrapToRequest(FlipperRequestPriority.RIGHT_NOW)
        )
    }

    suspend fun collect(
        runId: Int,
        stats: BenchStats,
        end: CompletableDeferred<BenchMessage.End>
    ) {
        rpc.notificationFlow().collect { main ->
            val arrivalMs = TimeHelper.getNanoTime() / NANOS_IN_MS
            val bytes = main.app_data_exchange_request?.data_ ?: return@collect
            val message = BenchProtocol.decode(bytes.toByteArray()) ?: return@collect
            if (message.runId != runId) return@collect
            when (message) {
                is BenchMessage.Data -> stats.onPacket(message, arrivalMs)
                is BenchMessage.End -> end.complete(message)
            }
        }
    }
}
