package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.subghzstream.link.BenchMessage

private const val MS_IN_SECOND = 1000L
private const val MEDIAN = 50
private const val P99 = 99
private const val PERCENT = 100

/**
 * @param bytesPerSecond payload received between the first and the last packet
 * @param missing packets which Flipper has sent and phone never received,
 * without [BenchMessage.End] only holes between received packets are known
 * @param jitterMedianMs delivery delay above the fastest packet of the run
 */
data class BenchStatsSnapshot(
    val packets: Int,
    val bytes: Long,
    val durationMs: Long,
    val bytesPerSecond: Long,
    val missing: Long,
    val reordered: Int,
    val duplicated: Int,
    val corrupted: Int,
    val jitterMedianMs: Long,
    val jitterP99Ms: Long
)

class BenchStats {
    private val seen = HashSet<Long>()
    private val delays = ArrayList<Long>()
    private var maxSeq = -1L
    private var bytes = 0L
    private var firstPacketSize = 0
    private var firstArrivalMs = 0L
    private var lastArrivalMs = 0L
    private var reordered = 0
    private var duplicated = 0
    private var corrupted = 0

    @Synchronized
    fun onPacket(packet: BenchMessage.Data, arrivalMs: Long) {
        if (!packet.isCrcValid) {
            // Sequence number can't be trusted either, so packet is counted as missing too
            corrupted++
            return
        }
        if (!seen.add(packet.seq)) {
            duplicated++
            return
        }
        if (seen.size == 1) {
            firstArrivalMs = arrivalMs
            firstPacketSize = packet.size
        }
        lastArrivalMs = arrivalMs
        if (packet.seq < maxSeq) reordered++
        maxSeq = maxOf(maxSeq, packet.seq)
        bytes += packet.size
        delays.add(arrivalMs - packet.tickMs)
    }

    @Synchronized
    fun snapshot(end: BenchMessage.End? = null): BenchStatsSnapshot {
        val durationMs = lastArrivalMs - firstArrivalMs
        val sortedDelays = delays.sorted()
        return BenchStatsSnapshot(
            packets = seen.size,
            bytes = bytes,
            durationMs = durationMs,
            // The first packet only starts the clock
            bytesPerSecond = if (durationMs > 0) {
                (bytes - firstPacketSize) * MS_IN_SECOND / durationMs
            } else {
                0
            },
            missing = (end?.packets ?: (maxSeq + 1)) - seen.size,
            reordered = reordered,
            duplicated = duplicated,
            corrupted = corrupted,
            jitterMedianMs = sortedDelays.jitterPercentile(MEDIAN),
            jitterP99Ms = sortedDelays.jitterPercentile(P99)
        )
    }

    private fun List<Long>.jitterPercentile(percentile: Int): Long {
        if (isEmpty()) return 0
        return this[(size - 1) * percentile / PERCENT] - first()
    }
}
