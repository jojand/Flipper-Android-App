package com.flipperdevices.subghzstream.impl

import com.flipperdevices.subghzstream.link.BenchMessage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlin.math.abs

private const val HEADER_SIZE = 16
private const val CRC_OFFSET = 12

/**
 * Makes the same packets as Flipper does, format is described in BenchProtocol
 */
class TestPackets(private val runId: Int = 1) {
    private val samplesCrc = CRC32()
    private var seq = 0
    private var index = 0
    private var dropped = 0

    fun next(vararg samples: Int): ByteArray {
        val body = ByteArrayOutputStream()
        samples.forEach { sample ->
            var value = (abs(sample) shl 1) or (if (sample > 0) 1 else 0)
            while (value >= 0x80) {
                body.write(value or 0x80)
                value = value ushr 7
            }
            body.write(value)
        }
        samplesCrc.update(body.toByteArray())
        return raw(seq++, index, body.toByteArray()).also { index += samples.size }
    }

    fun drop(samples: Int) {
        index += samples
        dropped += samples
    }

    fun raw(seq: Int, index: Int, body: ByteArray): ByteArray {
        val bytes = ByteBuffer.allocate(HEADER_SIZE + Int.SIZE_BYTES + body.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(0xB5.toByte())
            .put(0x81.toByte())
            .putShort(runId.toShort())
            .putInt(seq)
            .putInt(0)
            .putInt(0)
            .putInt(index)
            .put(body)
        val crc = CRC32().apply {
            update(bytes.array(), 0, CRC_OFFSET)
            update(bytes.array(), HEADER_SIZE, bytes.capacity() - HEADER_SIZE)
        }
        return bytes.putInt(CRC_OFFSET, crc.value.toInt()).array()
    }

    fun end() = BenchMessage.End(
        runId = runId,
        status = 0,
        packets = seq.toLong(),
        bytes = 0,
        elapsedMs = 0,
        maxSendMs = 0,
        maxLagMs = 0,
        radioSamples = index.toLong(),
        radioOverruns = 0,
        sendFailures = 0,
        liveDropped = dropped.toLong(),
        liveCrc = samplesCrc.value
    )
}
