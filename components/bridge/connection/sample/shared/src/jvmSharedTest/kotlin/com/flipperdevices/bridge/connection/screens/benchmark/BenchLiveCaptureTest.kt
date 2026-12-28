package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.subghzstream.link.BenchDataSource
import com.flipperdevices.subghzstream.link.BenchLiveSegment
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchProtocol
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FIXTURE_CRC = 0xCA7EC208
private const val LONGEST = 0x3FFFFFFF

/**
 * Hex fixtures are produced by tests/protocol_test.c of the bt_bench Flipper application:
 * samples 0-2, five lost samples, samples 8-9
 */
class BenchLiveCaptureTest {
    private val first = "b581341200000000e8030000f92556c500000000d90402ffffffff07".hexToBytes()
    private val second = "b5813412010000004c0400003f0e3ed408000000f80abd05".hexToBytes()

    private fun decode(vararg packets: ByteArray) = BenchLiveCapture().apply {
        packets.forEach { onPacket(BenchProtocol.decode(it) as BenchMessage.Data, it) }
    }.decode()

    private fun end(samples: Long, dropped: Long, crc: Long = FIXTURE_CRC, overruns: Long = 0) =
        BenchMessage.End(1, 0, 2, 0, 0, 0, 0, samples, overruns, 0, dropped, 0, crc)

    private fun liveResult(durationSec: Int, end: BenchMessage.End, report: BenchLiveReport) =
        BenchResult(
            config = BenchConfig(
                linkType = BenchLinkType.NOTIFY,
                durationSec = durationSec,
                source = BenchDataSource.LIVE
            ),
            link = null,
            stats = BenchStats().snapshot(end.copy(packets = 0)),
            end = end,
            live = report
        )

    @Test
    fun `decode samples and find the gap`() {
        val stream = decode(first, second)
        assertArrayEquals(intArrayOf(300, -1, LONGEST), stream.segments[0].samples)
        assertArrayEquals(intArrayOf(-700, 350), stream.segments[1].samples)
        val report = stream.report(end(samples = 10, dropped = 5))
        assertEquals(5, report.samples)
        assertEquals(1, report.gaps)
        assertEquals(5, report.lostInGaps)
        assertTrue(report.isStreamIntact)
    }

    @Test
    fun `order of arrival and duplicates do not matter`() {
        assertTrue(decode(second, first, second).report(end(samples = 10, dropped = 5)).isStreamIntact)
    }

    @Test
    fun `lost packet breaks the stream`() {
        assertFalse(decode(second).report(end(samples = 10, dropped = 5)).isStreamIntact)
    }

    @Test
    fun `wrong count, crc or missing end breaks the stream`() {
        val stream = decode(first, second)
        assertFalse(stream.report(end(samples = 11, dropped = 5)).isStreamIntact)
        assertFalse(stream.report(end(samples = 10, dropped = 5, crc = 1)).isStreamIntact)
        assertFalse(stream.report(null).isStreamIntact)
    }

    @Test
    fun `cut varint is malformed`() {
        val packet = BenchMessage.Data(1, 0, 0, 0, isCrcValid = true)
        val stream = BenchLiveCapture()
            .apply { onPacket(packet, first.copyOf(first.size - 1)) }
            .decode()
        assertTrue(stream.segments.isEmpty())
        assertFalse(stream.report(end(samples = 0, dropped = 0, crc = 0)).isStreamIntact)
    }

    @Test
    fun `sample rates`() {
        // One second with 10 samples, then one second with 1000 samples
        val slow = IntArray(10) { 100_000 }
        val fast = IntArray(1000) { if (it % 2 == 0) -1000 else 1000 }
        val report = BenchLiveStream(
            segments = listOf(BenchLiveSegment(0, slow), BenchLiveSegment(10, fast)),
            crc = 0,
            isMalformed = false
        ).report(null)
        assertEquals(2000, report.airtimeMs)
        assertEquals(505, report.samplesPerSecond)
        assertEquals(1000, report.busiestSecond)
        assertEquals(0, report.gaps)
    }

    @Test
    fun `empty capture`() {
        val report = decode().report(end(samples = 0, dropped = 0, crc = 0))
        assertEquals(0, report.samples)
        assertEquals(0, report.busiestSecond)
        assertTrue(report.isStreamIntact)
    }

    @Test
    fun `verdict of a live run`() {
        val report = BenchLiveReport(5, 0, 0, 0, 0, 0, isStreamIntact = true)
        val end = end(samples = 5, dropped = 0)
        assertEquals(true, liveResult(60, end, report).isPassed)
        assertNull(liveResult(10, end, report).isPassed)
        assertEquals(false, liveResult(10, end.copy(liveDropped = 1), report).isPassed)
        assertEquals(false, liveResult(60, end.copy(radioOverruns = 1), report).isPassed)
        assertEquals(false, liveResult(60, end, report.copy(isStreamIntact = false)).isPassed)
    }

    @Test
    fun `sub file has no empty samples and splits long lines`() {
        val samples = IntArray(514) { if (it % 2 == 0) -it else it }
        val stream = BenchLiveStream(listOf(BenchLiveSegment(0, samples)), 0, false)
        val lines = Buffer().also { BenchCaptureStorage.writeSubFile(it, stream) }.readUtf8().trim().lines()
        assertEquals("Filetype: Flipper SubGhz RAW File", lines.first())
        assertEquals("Protocol: RAW", lines[4])
        assertTrue(lines[5].startsWith("RAW_Data: 1 -2 3 "))
        assertEquals("RAW_Data: 513", lines[6])
    }

    private fun String.hexToBytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
