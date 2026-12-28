package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.feature.provider.api.FFeatureProvider
import com.flipperdevices.bridge.connection.feature.provider.api.FFeatureStatus
import com.flipperdevices.bridge.connection.feature.provider.api.get
import com.flipperdevices.bridge.connection.feature.provider.api.getSync
import com.flipperdevices.bridge.connection.feature.rpc.api.exception.FRpcStorageNotExistException
import com.flipperdevices.bridge.connection.feature.storage.api.FStorageFeatureApi
import com.flipperdevices.core.ktx.jre.FlipperDispatchers
import com.flipperdevices.core.log.LogTagProvider
import com.flipperdevices.core.log.info
import com.flipperdevices.core.log.warn
import dev.zacsweers.metro.Inject
import flipperapp.components.bridge.connection.sample.shared.generated.resources.Res
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import okio.Path.Companion.toPath
import okio.buffer

private const val APP_RESOURCE = "files/bt_bench.fap"
private const val APPS_DIR = "/ext/apps"
private const val APP_DIR = "$APPS_DIR/Bluetooth"

// Must not end with .fap, otherwise Flipper shows it in the list of applications
private const val TEMP_PATH = "$BENCH_APP_PATH.tmp"

enum class BenchAppStatus(val text: String) {
    UNKNOWN("unknown, Flipper is not connected"),
    CHECKING("checking..."),
    MISSING("not installed"),
    OUTDATED("another version is installed"),
    UP_TO_DATE("up to date"),
    CHECK_FAILED("check failed")
}

/**
 * Keeps bt_bench on Flipper the same as the one bundled with this application,
 * because they have to speak the same version of [BenchProtocol]
 */
class BenchAppInstaller @Inject constructor(
    private val featureProvider: FFeatureProvider
) : LogTagProvider {
    override val TAG = "BenchAppInstaller"

    /**
     * Checks the application again after each connection
     */
    fun getStatus(): Flow<BenchAppStatus> = featureProvider.get<FStorageFeatureApi>().mapLatest { status ->
        when (status) {
            is FFeatureStatus.Supported -> getStatus(status.featureApi)
            FFeatureStatus.Retrieving -> BenchAppStatus.CHECKING
            FFeatureStatus.NotFound, FFeatureStatus.Unsupported -> BenchAppStatus.UNKNOWN
        }
    }

    suspend fun install(onStatus: (String) -> Unit) {
        val storage = checkNotNull(featureProvider.getSync<FStorageFeatureApi>()) { "Flipper is not connected" }
        onStatus("Checking bt_bench on Flipper")
        if (getStatus(storage) == BenchAppStatus.UP_TO_DATE) return

        val bytes = Res.readBytes(APP_RESOURCE)
        val md5 = bytes.toMd5()
        val uploadApi = storage.uploadApi()
        // They fail if directories already exist
        uploadApi.mkdir(APPS_DIR)
        uploadApi.mkdir(APP_DIR)

        // An interrupted upload must not damage the installed version
        onStatus("Uploading bt_bench, ${bytes.size} B")
        withContext(FlipperDispatchers.workStealingDispatcher) {
            uploadApi.sink(TEMP_PATH).buffer().use { it.write(bytes) }
        }
        check(storage.md5Api().md5(TEMP_PATH).getOrThrow() == md5) { "Uploaded file is damaged, try again" }

        onStatus("Replacing bt_bench")
        uploadApi.move(TEMP_PATH.toPath(), BENCH_APP_PATH.toPath()).getOrElse {
            throw IllegalStateException("Can't replace bt_bench, close it on Flipper and try again", it)
        }
        check(getStatus(storage) == BenchAppStatus.UP_TO_DATE) { "bt_bench is not replaced, try again" }
        info { "bt_bench $md5 is installed" }
    }

    private suspend fun getStatus(storage: FStorageFeatureApi): BenchAppStatus {
        val expected = Res.readBytes(APP_RESOURCE).toMd5()
        return storage.md5Api().md5(BENCH_APP_PATH).fold(
            onSuccess = { actual ->
                info { "bt_bench on Flipper is $actual, bundled is $expected" }
                if (actual == expected) BenchAppStatus.UP_TO_DATE else BenchAppStatus.OUTDATED
            },
            onFailure = { error ->
                warn { "Failed to check bt_bench: $error" }
                if (error is FRpcStorageNotExistException) BenchAppStatus.MISSING else BenchAppStatus.CHECK_FAILED
            }
        )
    }

    private fun ByteArray.toMd5(): String = toByteString().md5().hex()
}
