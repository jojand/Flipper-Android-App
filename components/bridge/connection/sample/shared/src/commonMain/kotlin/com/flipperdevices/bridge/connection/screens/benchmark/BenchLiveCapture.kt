package com.flipperdevices.bridge.connection.screens.benchmark

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TreeMap
import java.util.zip.CRC32

private const val INDEX_SIZE = 4
private const val UINT_MASK = 0xFFFFFFFFL
private const val VARINT_BITS = 7
private const val VARINT_MASK = 0x7F
private const val VARINT_MAX_SHIFT = 28
private const val US_IN_SECOND = 1_000_000L

/**
 * Samples without any gap between them: positive is a high level, negative is a low one, in microseconds
 */
class BenchLiveSegment(val firstIndex: Long, val samples: IntArray)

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
            val segment = decodePacket(bytes)
            if (segment == null) {
                isMalformed = true
            } else {
                val offset = BenchProtocol.DATA_HEADER_SIZE + INDEX_SIZE
                crc.update(bytes, offset, bytes.size - offset)
                segments.add(segment)
            }
        }
        return BenchLiveStream(segments, crc.value, isMalformed)
    }

    private fun decodePacket(bytes: ByteArray): BenchLiveSegment? {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(BenchProtocol.DATA_HEADER_SIZE)
        if (buffer.remaining() <= INDEX_SIZE) return null
        val firstIndex = buffer.getInt().toLong() and UINT_MASK
        val samples = IntArray(buffer.remaining())
        var count = 0
        while (buffer.hasRemaining()) {
            val value = buffer.getVarint() ?: return null
            val duration = (value shr 1).toInt()
            samples[count++] = if (value and 1L == 1L) duration else -duration
        }
        return BenchLiveSegment(firstIndex, samples.copyOf(count))
    }

    private fun ByteBuffer.getVarint(): Long? {
        var value = 0L
        for (shift in 0..VARINT_MAX_SHIFT step VARINT_BITS) {
            if (!hasRemaining()) return null
            val byte = get().toInt()
            value = value or ((byte and VARINT_MASK).toLong() shl shift)
            if (byte >= 0) return value.takeIf { it <= UINT_MASK }
        }
        return null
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
