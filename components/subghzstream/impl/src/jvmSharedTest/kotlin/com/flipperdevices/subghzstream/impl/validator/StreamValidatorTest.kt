package com.flipperdevices.subghzstream.impl.validator

import com.flipperdevices.subghzstream.impl.TestPackets
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamValidatorTest {
    private val validator = StreamValidator()
    private val packets = TestPackets()

    private fun receive(bytes: ByteArray) =
        validator.onPacket(BenchProtocol.decode(bytes) as BenchMessage.Data, bytes)

    @Test
    fun `complete stream`() {
        repeat(3) { assertTrue(receive(packets.next(300, -500, 700))) }
        assertEquals(StreamVerdict.Complete, validator.finish(packets.end()))
        val counters = validator.getCounters()
        assertEquals(9, counters.samples)
        assertEquals(3, counters.packets)
        assertFalse(counters.hasLoss)
    }

    @Test
    fun `empty stream is complete`() {
        assertEquals(StreamVerdict.Complete, validator.finish(packets.end()))
    }

    @Test
    fun `packets made by the flipper code with a gap between them`() {
        // The same fixtures as in BenchLiveCaptureTest: samples 0-2, five lost samples, samples 8-9
        receive("b581341200000000e8030000f92556c500000000d90402ffffffff07".hexToByteArray())
        assertFalse(validator.getCounters().hasLoss)
        receive("b5813412010000004c0400003f0e3ed408000000f80abd05".hexToByteArray())
        assertEquals(5, validator.getCounters().samples)
        assertEquals(5, validator.getCounters().lostOnFlipper)
        val end = packets.end().copy(packets = 2, radioSamples = 10, liveDropped = 5, liveCrc = 0xCA7EC208)
        assertEquals(StreamVerdict.Incomplete(isMismatched = false), validator.finish(end))
    }

    @Test
    fun `lost packet`() {
        receive(packets.next(1, -2))
        packets.next(3, -4, 5)
        receive(packets.next(6, -7))
        val counters = validator.getCounters()
        assertEquals(1, counters.missingPackets)
        assertEquals(3, counters.lostOverBluetooth)
        assertEquals(0, counters.lostOnFlipper)
        assertEquals(StreamVerdict.Incomplete(isMismatched = false), validator.finish(packets.end()))
        assertEquals(counters, validator.getCounters())
    }

    @Test
    fun `lost last packet is found at the end`() {
        receive(packets.next(1, -2))
        packets.next(3, -4, 5)
        assertFalse(validator.getCounters().hasLoss)
        assertEquals(StreamVerdict.Incomplete(isMismatched = false), validator.finish(packets.end()))
        assertEquals(1, validator.getCounters().missingPackets)
        assertEquals(3, validator.getCounters().lostOverBluetooth)
    }

    @Test
    fun `samples lost on flipper`() {
        receive(packets.next(1, -2))
        packets.drop(4)
        receive(packets.next(3, -4))
        packets.drop(2)
        assertEquals(4, validator.getCounters().lostOnFlipper)
        assertEquals(StreamVerdict.Incomplete(isMismatched = false), validator.finish(packets.end()))
        assertEquals(6, validator.getCounters().lostOnFlipper)
        assertEquals(0, validator.getCounters().lostOverBluetooth)
    }

    @Test
    fun `both losses at once are counted as lost over bluetooth`() {
        receive(packets.next(1))
        packets.next(2, -3)
        packets.drop(5)
        receive(packets.next(4))
        assertEquals(7, validator.getCounters().lostOverBluetooth)
        assertEquals(0, validator.getCounters().lostOnFlipper)
    }

    @Test
    fun `damaged packet`() {
        receive(packets.next(1, -2))
        val damaged = packets.next(3, -4)
        damaged[damaged.size - 1] = 9
        assertTrue(receive(damaged))
        receive(packets.next(5, -6))
        val counters = validator.getCounters()
        assertEquals(1, counters.damagedPackets)
        assertEquals(1, counters.missingPackets)
        assertEquals(2, counters.lostOverBluetooth)
        assertEquals(StreamVerdict.Incomplete(isMismatched = false), validator.finish(packets.end()))
    }

    @Test
    fun `repeated packet is not added again`() {
        val first = packets.next(1, -2)
        receive(first)
        assertTrue(receive(first))
        assertEquals(1, validator.getCounters().repeatedPackets)
        assertEquals(2, validator.getCounters().samples)
        assertEquals(StreamVerdict.Incomplete(isMismatched = false), validator.finish(packets.end()))
    }

    @Test
    fun `missing end`() {
        receive(packets.next(1, -2))
        assertEquals(StreamVerdict.Unknown, validator.finish(null))
    }

    @Test
    fun `failed status`() {
        receive(packets.next(1, -2))
        assertEquals(StreamVerdict.Failed(1), validator.finish(packets.end().copy(status = 1)))
    }

    @Test
    fun `overrun makes the stream incomplete`() {
        receive(packets.next(1, -2))
        val end = packets.end().copy(radioOverruns = 1)
        assertEquals(StreamVerdict.Incomplete(isMismatched = false), validator.finish(end))
    }

    @Test
    fun `wrong crc or count`() {
        fun finish(change: BenchMessage.End.() -> BenchMessage.End): StreamVerdict {
            val packets = TestPackets()
            val validator = StreamValidator()
            val bytes = packets.next(1, -2)
            validator.onPacket(BenchProtocol.decode(bytes) as BenchMessage.Data, bytes)
            return validator.finish(packets.end().change())
        }
        assertEquals(StreamVerdict.Complete, finish { this })
        assertEquals(StreamVerdict.Incomplete(isMismatched = true), finish { copy(liveCrc = liveCrc xor 1) })
        assertEquals(StreamVerdict.Incomplete(isMismatched = true), finish { copy(radioSamples = 1) })
        assertEquals(StreamVerdict.Incomplete(isMismatched = true), finish { copy(packets = 0) })
    }

    @Test
    fun `unknown format`() {
        assertFalse("cut varint", receive(packets.raw(seq = 0, index = 0, body = byteArrayOf(0x80.toByte()))))
        assertFalse("no samples", receive(packets.raw(seq = 0, index = 0, body = byteArrayOf())))
        receive(packets.next(1, -2))
        assertFalse("index goes back", receive(packets.raw(seq = 1, index = 1, body = byteArrayOf(2))))
    }
}
