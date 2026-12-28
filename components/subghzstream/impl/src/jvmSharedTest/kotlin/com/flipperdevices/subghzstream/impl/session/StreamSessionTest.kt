package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.bridge.connection.config.api.model.FDeviceFlipperZeroBleModel
import com.flipperdevices.bridge.connection.orchestrator.api.FDeviceOrchestrator
import com.flipperdevices.bridge.connection.orchestrator.api.model.ConnectingStatus
import com.flipperdevices.bridge.connection.orchestrator.api.model.DisconnectStatus
import com.flipperdevices.bridge.connection.orchestrator.api.model.FDeviceConnectStatus
import com.flipperdevices.bridge.connection.service.api.FConnectionService
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkInfo
import com.flipperdevices.bridge.connection.transport.common.api.serial.FSerialLinkPriority
import com.flipperdevices.bridge.synchronization.api.SynchronizationApi
import com.flipperdevices.core.preference.pb.FlipperZeroBle
import com.flipperdevices.subghzstream.impl.TestPackets
import com.flipperdevices.subghzstream.impl.validator.StreamVerdict
import com.flipperdevices.subghzstream.link.BenchAppRefusedException
import com.flipperdevices.subghzstream.link.BenchMessage
import com.flipperdevices.subghzstream.link.BenchNotifyLink
import com.flipperdevices.subghzstream.link.BenchPacket
import com.flipperdevices.subghzstream.link.BenchStart
import com.flipperdevices.subghzstream.link.BenchTransport
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val MINUTE_MS = 60_000L
private const val PREPARED_MS = 5000L

private class RpcError : Throwable("RPC error")

class StreamSessionTest {
    private val device = FDeviceFlipperZeroBleModel(
        name = "R3ikw",
        address = "80:E1:27:00:00:00",
        hardwareColor = FlipperZeroBle.HardwareColor.WHITE
    )
    private val events = mutableListOf<String>()
    private val states = mutableListOf<StreamState>()
    private val stop = CompletableDeferred<Unit>()
    private val orchestratorState = MutableStateFlow<FDeviceConnectStatus>(
        FDeviceConnectStatus.Connected(CoroutineScope(Job()), device, mockk())
    )
    private var isSynchronizing = false
    private var hasPermission = true

    private val connectionService = mockk<FConnectionService> {
        every { disconnect(force = true) } answers {
            events.add("disconnect")
            orchestratorState.value = FDeviceConnectStatus.Disconnected(
                device,
                DisconnectStatus.REPORTED_BY_TRANSPORT
            )
        }
        every { forceReconnect() } answers { events.add("reconnect") }
    }
    private val orchestrator = mockk<FDeviceOrchestrator> { every { getState() } returns orchestratorState }
    private val synchronizationApi = mockk<SynchronizationApi> {
        every { isSynchronizationRunning() } answers { isSynchronizing }
    }
    private val launcher = FakeLauncher()
    private val transport = FakeTransport()
    private val link = FakeLink()

    private fun TestScope.launchSession(): Deferred<StreamState> {
        val session = StreamSession(
            permissionChecker = { hasPermission },
            launcher = launcher,
            orchestrator = orchestrator,
            connectionService = connectionService,
            synchronizationApi = synchronizationApi,
            notifyLink = link
        )
        session.timeSource = testScheduler.timeSource
        return async { session.run(stop, states::add) }
    }

    private fun assertRestored() {
        assertEquals("reconnect", events.last())
        assertEquals(1, events.count { it == "reconnect" })
        assertTrue(events.indexOf("close") in 0 until events.lastIndex)
    }

    @Test
    fun `normal stop`() = runTest {
        val result = launchSession()
        delay(PREPARED_MS)
        transport.sendSamples(300, -500)
        delay(MINUTE_MS)
        val receiving = states.last() as StreamState.Receiving
        assertEquals(2, receiving.progress.counters.samples)
        assertTrue(receiving.progress.hasNoData)

        stop.complete(Unit)
        val finished = result.await() as StreamState.Finished
        assertEquals(StreamVerdict.Complete, finished.verdict)
        assertEquals(StreamState.Finishing, states.last())
        assertEquals(
            listOf("install", "start", "disconnect", "open", "sendStart", "sendStop", "close", "reconnect"),
            events
        )
    }

    @Test
    fun `start is refused without permission, connection or during synchronization`() = runTest {
        hasPermission = false
        assertEquals(StreamState.Failed(StreamError.NoPermission), launchSession().await())
        hasPermission = true
        isSynchronizing = true
        assertEquals(StreamState.Failed(StreamError.Synchronizing), launchSession().await())
        orchestratorState.value = FDeviceConnectStatus.Disconnected(device, DisconnectStatus.ERROR_UNKNOWN)
        assertEquals(StreamState.Failed(StreamError.NotConnected), launchSession().await())
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun `synchronization started during installation`() = runTest {
        launcher.onInstall = { isSynchronizing = true }
        assertEquals(StreamState.Failed(StreamError.Synchronizing), launchSession().await())
        assertEquals(listOf("install"), events)
    }

    @Test
    fun `connection stays when application is refused`() = runTest {
        launcher.onStart = { throw BenchAppRefusedException(IllegalStateException()) }
        assertEquals(StreamState.Failed(StreamError.AppRefused), launchSession().await())
        assertEquals(listOf("install", "start"), events)
    }

    @Test
    fun `connection is restored when start is not answered`() = runTest {
        launcher.onStart = { error("No answer") }
        assertEquals(StreamState.Failed(StreamError.Other("No answer")), launchSession().await())
        assertEquals("reconnect", events.last())
    }

    @Test
    fun `connection is restored when application is not found`() = runTest {
        link.onOpen = { error("Not found") }
        assertEquals(StreamState.Failed(StreamError.Other("Not found")), launchSession().await())
        assertEquals("reconnect", events.last())
    }

    @Test
    fun `error which is not an exception`() = runTest {
        launcher.onInstall = { throw RpcError() }
        assertEquals(StreamState.Failed(StreamError.Other("RPC error")), launchSession().await())
    }

    @Test
    fun `lost link`() = runTest {
        val result = launchSession()
        delay(PREPARED_MS)
        transport.sendSamples(300, -500)
        transport.packets.close(IllegalStateException("Link is lost"))
        val finished = result.await() as StreamState.Finished
        assertEquals(StreamVerdict.Unknown, finished.verdict)
        assertEquals(2, finished.progress.counters.samples)
        assertRestored()
    }

    @Test
    fun `end never arrives`() = runTest {
        transport.isEndSent = false
        val result = launchSession()
        delay(PREPARED_MS)
        stop.complete(Unit)
        assertEquals(StreamVerdict.Unknown, (result.await() as StreamState.Finished).verdict)
        assertRestored()
    }

    @Test
    fun `flipper stops because of an error`() = runTest {
        val result = launchSession()
        delay(PREPARED_MS)
        transport.sendEnd(status = 1)
        assertEquals(StreamVerdict.Failed(1), (result.await() as StreamState.Finished).verdict)
        assertRestored()
    }

    @Test
    fun `unknown format ends the stream`() = runTest {
        val result = launchSession()
        delay(PREPARED_MS)
        transport.packets.send(BenchPacket(ByteArray(20), 0))
        assertEquals(StreamState.Failed(StreamError.UnknownFormat), result.await())
        assertRestored()
    }

    @Test
    fun `start command fails`() = runTest {
        transport.onSendStart = { error("Start command timed out") }
        assertEquals(StreamState.Failed(StreamError.Other("Start command timed out")), launchSession().await())
        assertTrue("sendStop" in events)
        assertRestored()
    }

    @Test
    fun `stream ends when user asks for the normal connection`() = runTest {
        val result = launchSession()
        delay(PREPARED_MS)
        orchestratorState.value = FDeviceConnectStatus.Connecting(device, ConnectingStatus.CONNECTING)
        assertEquals(StreamVerdict.Complete, (result.await() as StreamState.Finished).verdict)
        assertRestored()
    }

    @Test
    fun `screen is closed during installation`() = runTest {
        launcher.onInstall = { awaitCancellation() }
        val result = launchSession()
        delay(PREPARED_MS)
        stop.complete(Unit)
        assertEquals(StreamState.Idle, result.await())
        assertEquals(listOf("install"), events)
    }

    @Test
    fun `screen is closed before the stream begins`() = runTest {
        link.onOpen = { stop.complete(Unit) }
        assertEquals(StreamState.Idle, launchSession().await())
        // Application on Flipper exits when our connection is closed
        assertEquals(listOf("install", "start", "disconnect", "open", "close", "reconnect"), events)
    }

    private inner class FakeLauncher : StreamAppLauncher {
        var onInstall: suspend () -> Unit = {}
        var onStart: () -> Unit = {}

        override suspend fun install() {
            events.add("install")
            onInstall()
        }

        override suspend fun start() {
            events.add("start")
            onStart()
        }
    }

    private inner class FakeLink : BenchNotifyLink {
        var onOpen: () -> Unit = {}
        override val isSupported = true

        override suspend fun <T> withConnection(
            flipperName: String?,
            priority: FSerialLinkPriority?,
            onStatus: (String) -> Unit,
            block: suspend (BenchTransport) -> T
        ): T {
            assertEquals("R3ikw", flipperName)
            events.add("open")
            onOpen()
            return try {
                block(transport)
            } finally {
                events.add("close")
            }
        }
    }

    private inner class FakeTransport : BenchTransport {
        val packets = Channel<BenchPacket>(Channel.UNLIMITED)
        var isEndSent = true
        var onSendStart: () -> Unit = {}
        private lateinit var source: TestPackets

        fun sendSamples(vararg samples: Int) {
            packets.trySend(BenchPacket(source.next(*samples), 0))
        }

        fun sendEnd(status: Int = 0) {
            packets.trySend(BenchPacket(source.end().copy(status = status).encode(), 0))
        }

        override fun packets(): Flow<BenchPacket> = packets.receiveAsFlow()

        override suspend fun getLinkInfo(): FSerialLinkInfo? = null

        override suspend fun sendStart(start: BenchStart) {
            events.add("sendStart")
            onSendStart()
            source = TestPackets(start.runId)
        }

        override suspend fun sendStop() {
            events.add("sendStop")
            if (isEndSent && ::source.isInitialized) sendEnd()
        }
    }

    private fun BenchMessage.End.encode(): ByteArray {
        val buffer = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
            .put(0xB5.toByte())
            .put(0x82.toByte())
            .putShort(runId.toShort())
            .putInt(status)
        listOf(
            packets, bytes, elapsedMs, maxSendMs, maxLagMs, radioSamples, radioOverruns,
            sendFailures, liveDropped, liveMaxFill, liveCrc, freeHeap
        ).forEach { buffer.putInt(it.toInt()) }
        return buffer.array()
    }
}
