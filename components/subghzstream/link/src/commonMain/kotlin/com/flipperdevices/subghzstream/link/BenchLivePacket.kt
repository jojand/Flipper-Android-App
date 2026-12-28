package com.flipperdevices.subghzstream.link

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

private const val INDEX_SIZE = 4
private const val SAMPLES_OFFSET = BenchProtocol.DATA_HEADER_SIZE + INDEX_SIZE
private const val UINT_MASK = 0xFFFFFFFFL
private const val VARINT_BITS = 7
private const val VARINT_MASK = 0x7F
private const val VARINT_MAX_SHIFT = 28

/**
 * Samples without any gap between them: positive is a high level, negative is a low one, in microseconds
 */
class BenchLiveSegment(val firstIndex: Long, val samples: IntArray)

/**
 * Body of a live packet: index of its first sample and whole samples as varints
 */
object BenchLivePacket {
    /**
     * @return null if packet is malformed
     */
    fun decode(bytes: ByteArray): BenchLiveSegment? {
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

    /**
     * Adds samples the same way as Flipper does for [BenchMessage.End.liveCrc]
     */
    fun updateCrc(crc: CRC32, bytes: ByteArray) =
        crc.update(bytes, SAMPLES_OFFSET, bytes.size - SAMPLES_OFFSET)
}
