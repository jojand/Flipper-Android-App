package com.flipperdevices.subghzstream.impl.validator

import com.flipperdevices.subghzstream.link.BenchLivePacket
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchStatus
import java.util.zip.CRC32

/**
 * Checks packets of a live stream one by one and keeps only counters, so memory use is constant
 */
class StreamValidator {
    private val crc = CRC32()
    private var counters = StreamCounters()
    private var nextSeq = 0L
    private var nextIndex = 0L

    @Synchronized
    fun getCounters(): StreamCounters = counters

    /**
     * @return false if Flipper sent something what we don't understand, the stream makes no sense after that
     */
    @Synchronized
    fun onPacket(packet: BenchMessage.Data, bytes: ByteArray): Boolean {
        if (!packet.isCrcValid) {
            // Its sequence number can't be trusted, so the next valid packet shows it as missing
            counters = counters.copy(damagedPackets = counters.damagedPackets + 1)
            return true
        }
        if (packet.seq < nextSeq) {
            counters = counters.copy(repeatedPackets = counters.repeatedPackets + 1)
            return true
        }
        val segment = BenchLivePacket.decode(bytes) ?: return false
        val missingPackets = packet.seq - nextSeq
        val lostSamples = segment.firstIndex - nextIndex
        if (lostSamples < 0) return false

        BenchLivePacket.updateCrc(crc, bytes)
        nextSeq = packet.seq + 1
        nextIndex = segment.firstIndex + segment.samples.size
        counters = counters.copy(
            samples = counters.samples + segment.samples.size,
            bytes = counters.bytes + packet.size,
            packets = counters.packets + 1
        ).withLoss(missingPackets, lostSamples)
        return true
    }

    /**
     * Must be called once, when no more packets are expected
     *
     * @param end null if it never arrived
     */
    @Synchronized
    fun finish(end: BenchMessage.End?): StreamVerdict {
        if (end == null) return StreamVerdict.Unknown

        // Nothing follows the lost tail, so it is visible only here
        counters = counters.copy(overruns = end.radioOverruns).withLoss(
            missingPackets = (end.packets - nextSeq).coerceAtLeast(0),
            lostSamples = (end.radioSamples - nextIndex).coerceAtLeast(0)
        )
        if (end.status != BenchStatus.OK.code) return StreamVerdict.Failed(end.status)

        // Count and CRC32 can't match after a loss over Bluetooth, it would only repeat the same
        val isMismatched = counters.missingPackets == 0L && !isSameAs(end)
        return if (counters.hasLoss || isMismatched) {
            StreamVerdict.Incomplete(isMismatched)
        } else {
            StreamVerdict.Complete
        }
    }

    private fun isSameAs(end: BenchMessage.End): Boolean = crc.value == end.liveCrc &&
        counters.packets == end.packets &&
        counters.samples + end.liveDropped == end.radioSamples &&
        counters.lostOnFlipper == end.liveDropped

    /**
     * If both packets and samples are missing then the real cause is unknown, so Bluetooth is blamed
     */
    private fun StreamCounters.withLoss(missingPackets: Long, lostSamples: Long) = copy(
        missingPackets = this.missingPackets + missingPackets,
        lostOverBluetooth = lostOverBluetooth + if (missingPackets > 0) lostSamples else 0,
        lostOnFlipper = lostOnFlipper + if (missingPackets > 0) 0 else lostSamples
    )
}
