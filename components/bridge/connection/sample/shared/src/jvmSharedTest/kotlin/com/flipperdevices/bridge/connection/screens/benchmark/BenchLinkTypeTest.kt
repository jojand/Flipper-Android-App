package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.subghzstream.link.BenchDataSource
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BenchLinkTypeTest {
    private fun payloadAfterSwitch(from: BenchLinkType, to: BenchLinkType, payloadSize: Int): Int {
        return BenchConfig(linkType = from, payloadSize = payloadSize).withLinkType(to).payloadSize
    }

    @Test
    fun `payload is replaced with the closest one`() {
        assertEquals(243, payloadAfterSwitch(BenchLinkType.RPC, BenchLinkType.NOTIFY, 244))
        assertEquals(243, payloadAfterSwitch(BenchLinkType.RPC, BenchLinkType.NOTIFY, 512))
        assertEquals(244, payloadAfterSwitch(BenchLinkType.NOTIFY, BenchLinkType.RPC, 243))
    }

    @Test
    fun `available payload is kept`() {
        assertEquals(128, payloadAfterSwitch(BenchLinkType.RPC, BenchLinkType.NOTIFY, 128))
        assertEquals(400, payloadAfterSwitch(BenchLinkType.RPC, BenchLinkType.RPC, 400))
    }

    @Test
    fun `live data is available only over notifications`() {
        val live = BenchConfig(linkType = BenchLinkType.NOTIFY, source = BenchDataSource.LIVE)
        assertEquals(BenchDataSource.PATTERN, live.withLinkType(BenchLinkType.RPC).source)
        assertEquals(BenchDataSource.LIVE, live.withLinkType(BenchLinkType.NOTIFY).source)
    }

    @Test
    fun `bad config fails the run`() {
        val stats = BenchStats().snapshot()
        fun result(status: Int) = BenchResult(
            config = BenchConfig(linkType = BenchLinkType.NOTIFY),
            link = null,
            stats = stats,
            end = BenchMessage.End(1, status, 0, 0, 0, 0, 0, 0, 0, 0)
        )
        assertEquals(false, result(status = 3).isPassed)
        assertNull(result(status = 0).isPassed)
    }

    @Test
    fun `start command has options of the run`() {
        val config = BenchConfig(payloadSize = 128, radio = true, source = BenchDataSource.REPLAY)
        assertEquals(BenchStart(7, 128, BenchDataSource.REPLAY, radio = true), config.toStart(7))
    }
}
