package com.flipperdevices.bridge.connection.screens.benchmark

import com.flipperdevices.bridge.connection.config.api.model.FDeviceFlipperZeroBleModel
import com.flipperdevices.core.preference.pb.FlipperZeroBle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchLinkTypeTest {
    private fun payloadAfterSwitch(from: BenchLinkType, to: BenchLinkType, payloadSize: Int): Int {
        return BenchConfig(linkType = from, payloadSize = payloadSize).withLinkType(to).payloadSize
    }

    private fun flipperName(name: String) = BenchDeviceName.getFlipperName(
        FDeviceFlipperZeroBleModel(
            name = name,
            address = "80:E1:27:00:00:00",
            hardwareColor = FlipperZeroBle.HardwareColor.WHITE
        )
    )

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
    fun `only own flipper is matched when name is known`() {
        assertTrue(BenchDeviceName.isMatched("Bench R3ikw", "R3ikw"))
        assertFalse(BenchDeviceName.isMatched("Bench Other", "R3ikw"))
        assertFalse(BenchDeviceName.isMatched("Flipper R3ikw", "R3ikw"))
        assertFalse(BenchDeviceName.isMatched(null, "R3ikw"))
    }

    @Test
    fun `any bench is matched when name is unknown`() {
        assertTrue(BenchDeviceName.isMatched("Bench R3ikw", null))
        assertFalse(BenchDeviceName.isMatched("Flipper R3ikw", null))
        assertFalse(BenchDeviceName.isMatched(null, null))
    }

    @Test
    fun `address is not a flipper name`() {
        assertEquals("R3ikw", flipperName("R3ikw"))
        assertEquals("R3ikw", flipperName("Flipper R3ikw"))
        assertNull(flipperName("80:E1:27:00:00:00"))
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
}
