package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.subghzstream.impl.validator.StreamCounters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class StreamRateMeterTest {
    private val meter = StreamRateMeter()

    private fun update(timeMs: Int, samples: Long) = meter.update(
        StreamCounters(samples = samples, bytes = samples * 2, packets = samples),
        timeMs.milliseconds
    )

    @Test
    fun `only the last seconds are measured`() {
        assertEquals(0, update(0, 0).samplesPerSecond)
        assertEquals(1000, update(500, 500).samplesPerSecond)
        (2..10).forEach { update(it * 500, 500) }
        assertEquals(0, update(5500, 500).samplesPerSecond)
        val progress = update(6000, 1500)
        assertEquals(500, progress.samplesPerSecond)
        assertEquals(1000, progress.bytesPerSecond)
        assertEquals(6000, progress.durationMs)
    }

    @Test
    fun `no data`() {
        update(0, 0)
        update(1000, 1)
        assertFalse(update(5900, 1).hasNoData)
        assertTrue(update(6000, 1).hasNoData)
        assertFalse(update(6500, 2).hasNoData)
    }
}
