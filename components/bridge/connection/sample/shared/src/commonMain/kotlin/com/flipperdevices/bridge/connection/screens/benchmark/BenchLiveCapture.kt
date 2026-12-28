package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.subghzstream.link.BenchLivePacket
import com.flipperdevices.subghzstream.link.BenchLiveSegment
import com.flipperdevices.subghzstream.link.BenchMessage
import java.util.TreeMap
import java.util.zip.CRC32

private const val US_IN_SECOND = 1_000_000L

/**
 * @param lostInGaps samples which are missing between the received ones, by their indexes
 * @param isStreamIntact all samples which Flipper has sent are here and their CRC32 is the same
 * @param busiestSecond the largest number of samples in one second of the signal
 */
data class BenchLiveReport(
    val samples: Int,
    val gaps: Int,
    val lostInGaps: Long,
    val airtimeMs: Long,
    val samplesPerSecond: Long,
    val busiestSecond: Int,
    val isStreamIntact: Boolean,
    val file: String? = null
)

/**
 * Only collects packets during the run, everything else is done by [decode] when it is over
 */
class BenchLiveCapture {
    private val packets = TreeMap<Long, ByteArray>()

    @Synchronized
    fun onPacket(packet: BenchMessage.Data, bytes: ByteArray) {
        if (packet.isCrcValid) packets.putIfAbsent(packet.seq, bytes)
    }

    @Synchronized
    fun decode(): BenchLiveStream {
        val crc = CRC32()
        val segments = ArrayList<BenchLiveSegment>()
        var isMalformed = false
        packets.values.forEach { bytes ->
            val segment = BenchLivePacket.decode(bytes)
            if (segment == null) {
                isMalformed = true
            } else {
                BenchLivePacket.updateCrc(crc, bytes)
                segments.add(segment)
            }
        }
        return BenchLiveStream(segments, crc.value, isMalformed)
    }
}

class BenchLiveStream(
    val segments: List<BenchLiveSegment>,
    private val crc: Long,
    private val isMalformed: Boolean
) {
    fun report(end: BenchMessage.End?): BenchLiveReport {
        val count = segments.sumOf { it.samples.size }
        var nextIndex = 0L
        var gaps = 0
        var lostInGaps = 0L
        var isOrdered = true
        segments.forEach { segment ->
            val lost = segment.firstIndex - nextIndex
            if (lost < 0) isOrdered = false
            if (lost > 0) {
                gaps++
                lostInGaps += lost
            }
            nextIndex = segment.firstIndex + segment.samples.size
        }
        val airtimeUs = segments.sumOf { segment -> segment.samples.sumOf { it.toDuration() } }
        return BenchLiveReport(
            samples = count,
            gaps = gaps,
            lostInGaps = lostInGaps,
            airtimeMs = airtimeUs * MS_IN_SECOND / US_IN_SECOND,
            samplesPerSecond = if (airtimeUs > 0) count * US_IN_SECOND / airtimeUs else 0,
            busiestSecond = getBusiestSecond(count),
            isStreamIntact = end != null && !isMalformed && isOrdered && crc == end.liveCrc &&
                count + end.liveDropped == end.radioSamples
        )
    }

    /**
     * Lost samples take no time here, because their durations are unknown
     */
    private fun getBusiestSecond(count: Int): Int {
        val ends = LongArray(count)
        var time = 0L
        var last = 0
        var first = 0
        var busiest = 0
        segments.forEach { segment ->
            segment.samples.forEach { sample ->
                time += sample.toDuration()
                ends[last++] = time
                while (time - ends[first] >= US_IN_SECOND) first++
                busiest = maxOf(busiest, last - first)
            }
        }
        return busiest
    }

    private fun Int.toDuration(): Long = if (this < 0) -toLong() else toLong()

    private companion object {
        const val MS_IN_SECOND = 1000L
    }
}
