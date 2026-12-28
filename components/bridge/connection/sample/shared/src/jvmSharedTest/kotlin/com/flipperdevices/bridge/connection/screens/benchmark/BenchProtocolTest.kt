package com.flipperdevices.bridge.connection.screens.benchmark

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

private const val END_MESSAGE = "b58234120000000008000000800c0000e80300002d0000000c0000008813000001000000" +
    "040302010b000000520300002639f4cb00000100"

/**
 * Hex fixtures are produced by tests/protocol_test.c of the bt_bench Flipper application
 */
class BenchProtocolTest {
    private val data = "b58134120700000040e20100a60c6c71d9dadbdcdddedfe0e1e2e3e4e5e6e7e8".hexToBytes()

    @Test
    fun `start command matches flipper parser`() {
        assertArrayEquals(
            "b50103039001983a00003412".hexToBytes(),
            BenchProtocol.encodeStart(
                runId = 0x1234,
                payloadSize = 400,
                rate = 15000,
                radio = true,
                source = BenchDataSource.REPLAY
            )
        )
    }

    @Test
    fun `decode data packet`() {
        assertEquals(
            BenchMessage.Data(runId = 0x1234, seq = 7, tickMs = 123456, size = 32, isCrcValid = true),
            BenchProtocol.decode(data)
        )
    }

    @Test
    fun `detect corrupted packet`() {
        data[20] = 0
        assertFalse((BenchProtocol.decode(data) as BenchMessage.Data).isCrcValid)
    }

    @Test
    fun `decode end message`() {
        assertEquals(
            BenchMessage.End(
                runId = 0x1234,
                status = 0,
                packets = 8,
                bytes = 3200,
                elapsedMs = 1000,
                maxSendMs = 45,
                maxLagMs = 12,
                radioSamples = 5000,
                radioOverruns = 1,
                sendFailures = 0x01020304,
                liveDropped = 11,
                liveMaxFill = 850,
                liveCrc = 0xCBF43926,
                freeHeap = 65536
            ),
            BenchProtocol.decode(
                END_MESSAGE.hexToBytes()
            )
        )
    }

    @Test
    fun `ignore end message of older versions`() {
        assertNull(
            BenchProtocol.decode(
                "b58234120000000008000000800c0000e80300002d0000000c0000008813000001000000".hexToBytes()
            )
        )
        assertNull(
            BenchProtocol.decode(
                "b58234120000000008000000800c0000e80300002d0000000c000000881300000100000004030201".hexToBytes()
            )
        )
    }

    @Test
    fun `live start command`() {
        val config = BenchConfig(
            linkType = BenchLinkType.NOTIFY,
            payloadSize = 243,
            source = BenchDataSource.LIVE
        )
        assertArrayEquals("b5010304f300000000003412".hexToBytes(), BenchProtocol.encodeStart(config, 0x1234))
    }

    @Test
    fun `describe status`() {
        assertEquals("OK", BenchStatus.describe(0))
        assertEquals("BAD_CONFIG", BenchStatus.describe(3))
        assertEquals("UNKNOWN(42)", BenchStatus.describe(42))
    }

    @Test
    fun `ignore foreign data`() {
        assertNull(BenchProtocol.decode(ByteArray(64)))
        assertNull(BenchProtocol.decode(byteArrayOf()))
    }

    private fun String.hexToBytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
