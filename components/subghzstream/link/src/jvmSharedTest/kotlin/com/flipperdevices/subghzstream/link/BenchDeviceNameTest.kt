package com.flipperdevices.subghzstream.link

import com.flipperdevices.bridge.connection.config.api.model.FDeviceFlipperZeroBleModel
import com.flipperdevices.core.preference.pb.FlipperZeroBle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchDeviceNameTest {
    private fun flipperName(name: String) = BenchDeviceName.getFlipperName(
        FDeviceFlipperZeroBleModel(
            name = name,
            address = "80:E1:27:00:00:00",
            hardwareColor = FlipperZeroBle.HardwareColor.WHITE
        )
    )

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
}
