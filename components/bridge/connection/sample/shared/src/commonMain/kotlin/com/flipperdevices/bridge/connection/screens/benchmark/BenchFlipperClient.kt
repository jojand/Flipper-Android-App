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
import com.flipperdevices.protobuf.app.StartRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString

const val BENCH_APP_PATH = "/ext/apps/Bluetooth/bt_bench.fap"
private const val APP_ARGS_RPC = "RPC"
private const val APP_ARGS_NOTIFY = "NOTIFY"
private const val APP_START_TIMEOUT_MS = 10_000L
private const val START_ATTEMPTS = 15
private const val START_RETRY_MS = 300L
private const val NANOS_IN_MS = 1_000_000L

class BenchAppRefusedException(cause: Throwable) : IllegalStateException(
    "Flipper can't start bt_bench. Close the open application on Flipper and check $BENCH_APP_PATH",
    cause
)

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
        requestStart(APP_ARGS_RPC).onFailure {
            // It fails if application is already running, which is fine.
            // If another one is running then start command is going to fail.
            info { "Application is not started: $it" }
        }
    }

    /**
     * Soon after the answer application replaces the Bluetooth profile and this link is lost
     *
     * @throws BenchAppRefusedException if application is definitely not started and link remains,
     * after any other error application may be running
     */
    suspend fun startNotifyApplication() {
        // Not cancellable, because we have to know whether the link is going to be lost
        val result = withContext(NonCancellable) {
            try {
                withTimeoutOrNull(APP_START_TIMEOUT_MS) { requestStart(APP_ARGS_NOTIFY) }
            } catch (e: CancellationException) {
                // It is not our cancellation, request is cancelled when link is lost
                throw IllegalStateException("Connection is lost on start of bt_bench", e)
            }
        }
        checkNotNull(result) { "Flipper doesn't answer on start of bt_bench" }
            .onFailure { throw BenchAppRefusedException(it) }
        info { "Application is started in notify mode" }
    }

    private suspend fun requestStart(args: String): Result<Main> = rpc.requestOnce(
        Main(
            app_start_request = StartRequest(name = BENCH_APP_PATH, args = args)
        ).wrapToRequest(FlipperRequestPriority.FOREGROUND)
    )

    override suspend fun sendStart(config: BenchConfig, runId: Int) {
        val command = BenchProtocol.encodeStart(config, runId)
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
