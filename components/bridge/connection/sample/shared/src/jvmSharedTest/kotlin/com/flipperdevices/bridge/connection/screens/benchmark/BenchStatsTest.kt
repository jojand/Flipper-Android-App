package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.subghzstream.link.BenchMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class BenchStatsTest {
    private val stats = BenchStats()

    private fun receive(seq: Long, arrivalMs: Long, tickMs: Long = arrivalMs, isCrcValid: Boolean = true) {
        stats.onPacket(BenchMessage.Data(1, seq, tickMs, 100, isCrcValid), arrivalMs)
    }

    private fun end(packets: Long) = BenchMessage.End(1, 0, packets, 0, 0, 0, 0, 0, 0, 0)

    @Test
    fun `speed is measured between first and last packet`() {
        (0L..10L).forEach { receive(seq = it, arrivalMs = 5000 + it * 10) }
        val snapshot = stats.snapshot(end(11))
        assertEquals(10_000, snapshot.bytesPerSecond)
        assertEquals(0, snapshot.missing)
        assertEquals(0, snapshot.reordered)
    }

    @Test
    fun `reordered packet is not missing`() {
        listOf(0L, 2L, 1L, 3L).forEachIndexed { i, seq -> receive(seq, i.toLong()) }
        val snapshot = stats.snapshot(end(4))
        assertEquals(1, snapshot.reordered)
        assertEquals(0, snapshot.missing)
    }

    @Test
    fun `lost tail is found by end message`() {
        receive(0, 0)
        receive(2, 1)
        assertEquals(1, stats.snapshot().missing)
        assertEquals(3, stats.snapshot(end(5)).missing)
    }

    @Test
    fun `duplicated and corrupted packets do not add bytes`() {
        receive(0, 0)
        receive(0, 1)
        receive(1, 2, isCrcValid = false)
        val snapshot = stats.snapshot(end(2))
        assertEquals(100, snapshot.bytes)
        assertEquals(1, snapshot.duplicated)
        assertEquals(1, snapshot.corrupted)
        assertEquals(1, snapshot.missing)
    }

    @Test
    fun `jitter ignores clock offset`() {
        receive(0, arrivalMs = 1000, tickMs = 100_000)
        receive(1, arrivalMs = 1015, tickMs = 100_010)
        receive(2, arrivalMs = 1050, tickMs = 100_020)
        val snapshot = stats.snapshot()
        assertEquals(5, snapshot.jitterMedianMs)
    }

    @Test
    fun `empty run`() {
        assertEquals(0, stats.snapshot().bytesPerSecond)
        assertEquals(0, stats.snapshot().missing)
    }
}
