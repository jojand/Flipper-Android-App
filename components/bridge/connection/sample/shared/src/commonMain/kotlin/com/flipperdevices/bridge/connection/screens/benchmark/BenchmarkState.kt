package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.subghzstream.link.BenchAppStatus
import com.flipperdevices.subghzstream.link.BenchDataSource
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchStart
import com.flipperdevices.subghzstream.link.BenchStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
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

    val sources: ImmutableList<BenchDataSource>
        get() = when (this) {
            RPC -> RPC_SOURCES
            NOTIFY -> NOTIFY_SOURCES
        }

    companion object {
        private val RPC_SOURCES = persistentListOf(BenchDataSource.PATTERN, BenchDataSource.REPLAY)
        private val NOTIFY_SOURCES = BenchDataSource.entries.toImmutableList()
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
    val source: BenchDataSource = BenchDataSource.PATTERN
) {
    val isRadioOn: Boolean
        get() = radio || source == BenchDataSource.LIVE

    fun toStart(runId: Int) = BenchStart(
        runId = runId,
        payloadSize = payloadSize,
        source = source,
        radio = radio
    )

    /**
     * Replaces options which are not available on the new link with the closest ones
     */
    fun withLinkType(linkType: BenchLinkType) = copy(
        linkType = linkType,
        payloadSize = linkType.payloadSizes.minBy { abs(it - payloadSize) },
        source = if (source in linkType.sources) source else BenchDataSource.PATTERN
    )
}

data class BenchResult(
    val config: BenchConfig,
    val link: FSerialLinkInfo?,
    val stats: BenchStatsSnapshot,
    val end: BenchMessage.End?,
    val live: BenchLiveReport? = null
) {
    private val isClean = end != null &&
        end.status == BenchStatus.OK.code &&
        stats.missing == 0L &&
        stats.corrupted == 0

    private val isLiveComplete = live != null && end != null &&
        live.isStreamIntact &&
        live.gaps == 0 &&
        end.liveDropped == 0L &&
        end.radioOverruns == 0L

    /**
     * null if this run can't be compared with the target: it is too short
     * or its speed is defined by the capture. Speed of a live run is defined by the signal,
     * so it only has to be complete.
     */
    val isPassed: Boolean? = when {
        !isClean -> false
        config.source == BenchDataSource.LIVE && !isLiveComplete -> false
        config.source == BenchDataSource.REPLAY || config.durationSec < TARGET_DURATION_SEC -> null
        config.source == BenchDataSource.LIVE -> true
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
