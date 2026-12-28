package com.flipperdevices.subghzstream.link

import com.flipperdevices.bridge.connection.feature.rpc.api.FRpcFeatureApi
import com.flipperdevices.bridge.connection.feature.rpc.model.FlipperRequestPriority
import com.flipperdevices.bridge.connection.feature.rpc.model.wrapToRequest
import com.flipperdevices.protobuf.Main
import com.flipperdevices.protobuf.app.StartRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val BENCH_APP_PATH = "/ext/apps/Bluetooth/bt_bench.fap"
private const val APP_ARGS_NOTIFY = "NOTIFY"
private const val APP_START_TIMEOUT_MS = 10_000L

class BenchAppRefusedException(cause: Throwable) : IllegalStateException(
    "Flipper can't start bt_bench. Close the open application on Flipper and check $BENCH_APP_PATH",
    cause
)

/**
 * Soon after the answer application replaces the Bluetooth profile and the RPC link is lost
 *
 * @throws BenchAppRefusedException if application is definitely not started and link remains,
 * after any other error application may be running
 */
suspend fun FRpcFeatureApi.startNotifyBenchApp() {
    // Not cancellable, because we have to know whether the link is going to be lost
    val result = withContext(NonCancellable) {
        try {
            withTimeoutOrNull(APP_START_TIMEOUT_MS) { requestBenchAppStart(APP_ARGS_NOTIFY) }
        } catch (e: CancellationException) {
            // It is not our cancellation, request is cancelled when link is lost
            throw IllegalStateException("Connection is lost on start of bt_bench", e)
        }
    }
    checkNotNull(result) { "Flipper doesn't answer on start of bt_bench" }
        .onFailure { throw BenchAppRefusedException(it) }
}

suspend fun FRpcFeatureApi.requestBenchAppStart(args: String): Result<Main> = requestOnce(
    Main(
        app_start_request = StartRequest(name = BENCH_APP_PATH, args = args)
    ).wrapToRequest(FlipperRequestPriority.FOREGROUND)
)
