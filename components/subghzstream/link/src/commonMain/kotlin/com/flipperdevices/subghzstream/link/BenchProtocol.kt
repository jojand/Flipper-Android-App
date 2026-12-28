package com.flipperdevices.subghzstream.link

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

private const val MAGIC = 0xB5.toByte()
private const val VERSION: Byte = 3
private const val CMD_START: Byte = 0x01
private const val CMD_STOP: Byte = 0x02
private const val MSG_DATA = 0x81.toByte()
private const val MSG_END = 0x82.toByte()
private const val FLAG_RADIO = 1
private const val FLAG_REPLAY = 2
private const val FLAG_LIVE = 4
private const val START_SIZE = 12
private const val CRC_OFFSET = 12
private const val END_SIZE = 56
private const val BAD_CONFIG_CODE = 3
private const val NO_MEMORY_CODE = 4
private const val UINT_MASK = 0xFFFFFFFFL
private const val USHORT_MASK = 0xFFFF

sealed interface BenchMessage {
    val runId: Int

    data class Data(
        override val runId: Int,
        val seq: Long,
        val tickMs: Long,
        val size: Int,
        val isCrcValid: Boolean
    ) : BenchMessage

    data class End(
        override val runId: Int,
        val status: Int,
        val packets: Long,
        val bytes: Long,
        val elapsedMs: Long,
        val maxSendMs: Long,
        val maxLagMs: Long,
        val radioSamples: Long,
        val radioOverruns: Long,
        val sendFailures: Long,
        val liveDropped: Long = 0,
        val liveMaxFill: Long = 0,
        val liveCrc: Long = 0,
        val freeHeap: Long = 0
    ) : BenchMessage
}

enum class BenchStatus(val code: Int) {
    OK(0),
    RADIO_ERROR(1),
    REPLAY_ERROR(2),
    BAD_CONFIG(BAD_CONFIG_CODE),
    NO_MEMORY(NO_MEMORY_CODE);

    companion object {
        fun describe(code: Int): String = entries.find { it.code == code }?.name ?: "UNKNOWN($code)"
    }
}

/**
 * LIVE sends samples received by the radio of Flipper, so the radio is always on
 */
enum class BenchDataSource {
    PATTERN,
    REPLAY,
    LIVE
}

/**
 * @param rate limit in bytes per second, 0 means as fast as possible
 */
data class BenchStart(
    val runId: Int,
    val payloadSize: Int,
    val source: BenchDataSource,
    val radio: Boolean = false,
    val rate: Int = 0
)

/**
 * Wire format of the bt_bench Flipper application, see bench_protocol.h there
 */
object BenchProtocol {
    const val DATA_HEADER_SIZE = 16

    fun encodeStart(start: BenchStart): ByteArray {
        val flags = (if (start.radio) FLAG_RADIO else 0) or when (start.source) {
            BenchDataSource.PATTERN -> 0
            BenchDataSource.REPLAY -> FLAG_REPLAY
            BenchDataSource.LIVE -> FLAG_LIVE
        }
        return ByteBuffer.allocate(START_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .put(MAGIC)
            .put(CMD_START)
            .put(VERSION)
            .put(flags.toByte())
            .putShort(start.payloadSize.toShort())
            .putInt(start.rate)
            .putShort(start.runId.toShort())
            .array()
    }

    fun encodeStop(): ByteArray = byteArrayOf(MAGIC, CMD_STOP)

    fun decode(bytes: ByteArray): BenchMessage? {
        if (bytes.size < DATA_HEADER_SIZE || bytes[0] != MAGIC) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val type = buffer.get(1)
        buffer.position(2)
        val runId = buffer.getShort().toInt() and USHORT_MASK
        return when {
            type == MSG_DATA -> BenchMessage.Data(
                runId = runId,
                seq = buffer.getUInt(),
                tickMs = buffer.getUInt(),
                size = bytes.size,
                isCrcValid = buffer.getUInt() == calculateCrc(bytes)
            )

            type == MSG_END && bytes.size == END_SIZE -> BenchMessage.End(
                runId = runId,
                status = buffer.getInt(),
                packets = buffer.getUInt(),
                bytes = buffer.getUInt(),
                elapsedMs = buffer.getUInt(),
                maxSendMs = buffer.getUInt(),
                maxLagMs = buffer.getUInt(),
                radioSamples = buffer.getUInt(),
                radioOverruns = buffer.getUInt(),
                sendFailures = buffer.getUInt(),
                liveDropped = buffer.getUInt(),
                liveMaxFill = buffer.getUInt(),
                liveCrc = buffer.getUInt(),
                freeHeap = buffer.getUInt()
            )

            else -> null
        }
    }

    private fun calculateCrc(bytes: ByteArray): Long = CRC32().apply {
        update(bytes, 0, CRC_OFFSET)
        update(bytes, DATA_HEADER_SIZE, bytes.size - DATA_HEADER_SIZE)
    }.value

    private fun ByteBuffer.getUInt(): Long = getInt().toLong() and UINT_MASK
}
