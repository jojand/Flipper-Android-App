package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlin.math.abs

private const val TARGET_BYTES_PER_SECOND = 15_000L
private const val TARGET_DURATION_SEC = 60
private const val DEFAULT_PAYLOAD = 400
private const val DEFAULT_DURATION_SEC = 10

/**
 * RPC uses indications of the normal profile, NOTIFY uses notifications of the bt_bench profile
 */
enum class BenchLinkType {
    RPC,
    NOTIFY;

    val payloadSizes: ImmutableList<Int>
        get() = when (this) {
            RPC -> RPC_PAYLOAD_SIZES
            NOTIFY -> NOTIFY_PAYLOAD_SIZES
        }

    companion object {
        private val RPC_PAYLOAD_SIZES = persistentListOf(128, 244, 400, 512)
        private val NOTIFY_PAYLOAD_SIZES = persistentListOf(128, 243)
    }
}

/**
 * @param priority null means that nothing is requested and link stays as it is
 */
data class BenchConfig(
    val linkType: BenchLinkType = BenchLinkType.RPC,
    val payloadSize: Int = DEFAULT_PAYLOAD,
    val durationSec: Int = DEFAULT_DURATION_SEC,
    val priority: FSerialLinkPriority? = null,
    val radio: Boolean = false,
    val replay: Boolean = false
) {
    /**
     * Replaces payload with the closest one which is available on the new link
     */
    fun withLinkType(linkType: BenchLinkType) = copy(
        linkType = linkType,
        payloadSize = linkType.payloadSizes.minBy { abs(it - payloadSize) }
    )
}

data class BenchResult(
    val config: BenchConfig,
    val link: FSerialLinkInfo?,
    val stats: BenchStatsSnapshot,
    val end: BenchMessage.End?
) {
    private val isClean = end != null &&
        end.status == BenchStatus.OK.code &&
        stats.missing == 0L &&
        stats.corrupted == 0

    /**
     * null if this run can't be compared with the target: it is too short
     * or its speed is defined by the capture
     */
    val isPassed: Boolean? = when {
        !isClean -> false
        config.replay || config.durationSec < TARGET_DURATION_SEC -> null
        else -> stats.bytesPerSecond >= TARGET_BYTES_PER_SECOND
    }
}

data class BenchmarkState(
    val config: BenchConfig = BenchConfig(),
    val isRunning: Boolean = false,
    val appStatus: BenchAppStatus = BenchAppStatus.UNKNOWN,
    val status: String = "Connect Flipper and install bt_bench",
    val results: PersistentList<BenchResult> = persistentListOf()
)
