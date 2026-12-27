package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf

private const val TARGET_BYTES_PER_SECOND = 15_000L
private const val TARGET_DURATION_SEC = 60
private const val DEFAULT_PAYLOAD = 400
private const val DEFAULT_DURATION_SEC = 10

/**
 * @param priority null means that nothing is requested and link stays as it is
 */
data class BenchConfig(
    val payloadSize: Int = DEFAULT_PAYLOAD,
    val durationSec: Int = DEFAULT_DURATION_SEC,
    val priority: FSerialLinkPriority? = null,
    val radio: Boolean = false,
    val replay: Boolean = false
)

data class BenchResult(
    val config: BenchConfig,
    val link: FSerialLinkInfo?,
    val stats: BenchStatsSnapshot,
    val end: BenchMessage.End?
) {
    private val isClean = end != null &&
        end.status == 0 &&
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
    val status: String = "Install bt_bench.fap to SD card and connect Flipper",
    val results: PersistentList<BenchResult> = persistentListOf()
)
