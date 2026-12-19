package cz.goedel.irsendhex

import cz.goedel.irsendhex.ir.BootProtocol
import cz.goedel.irsendhex.ir.IrHexSender
import cz.goedel.irsendhex.ir.IrTransmitter
import cz.goedel.irsendhex.socket.HexReceiveResult
import cz.goedel.irsendhex.socket.HexSocketServer
import cz.goedel.irsendhex.socket.Rf24Target
import cz.goedel.irsendhex.socket.SocketServerState
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readBuffer
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.readString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

class HexSocketServerTest {
    private fun record(address: Int, type: Int, vararg data: Int): String {
        val b = listOf(data.size, address shr 8, address and 0xFF, type) + data.toList()
        return ":" + (b + (-b.sum() and 0xFF)).joinToString("") { "%02X".format(it) }
    }

    private val validHex = listOf(
        record(0x0000, 0, 0x12, 0x34, 0x56),
        record(0x0040, 0, 0x78),
        record(0x0000, 1),
    ).joinToString("\n") + "\n"

    private class FakeIrTransmitter(
        override val hasEmitter: Boolean = true,
    ) : IrTransmitter {
        val transmissions = mutableListOf<Pair<Int, IntArray>>()

        override fun transmit(carrierHz: Int, pattern: IntArray) {
            transmissions.add(carrierHz to pattern.copyOf())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun irHexSenderTransmitsLauncherAndRounds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fakeIr = FakeIrTransmitter()
        val sender = IrHexSender(
            transmitter = fakeIr,
            ioDispatcher = dispatcher,
            elapsedRealtimeMs = { testScheduler.currentTime },
        )
        val firmware = cz.goedel.irsendhex.ir.IntelHex.parse(validHex)
        val config = Settings(carrierHz = 38_000, rounds = 2, gapMs = 20, bitUs = 500, startSymbol = "4655")
        val statuses = mutableListOf<Status>()

        sender.send(firmware, config) { statuses.add(it) }

        val expectedLauncher = BootProtocol.launch(0x4655, 500).pattern
        val expectedRound = BootProtocol.round(firmware, 0x4655, 500).map { it.pattern }
        // 3x launch + 2 rounds * 2 pages = 7 transmissions
        assertEquals(7, fakeIr.transmissions.size)
        assertTrue(fakeIr.transmissions.all { it.first == 38_000 })
        repeat(BootProtocol.LAUNCH_REPEATS) { i ->
            assertArrayEquals(expectedLauncher, fakeIr.transmissions[i].second)
        }
        assertArrayEquals(expectedRound[0], fakeIr.transmissions[3].second)
        assertArrayEquals(expectedRound[1], fakeIr.transmissions[4].second)
        assertArrayEquals(expectedRound[0], fakeIr.transmissions[5].second)
        assertArrayEquals(expectedRound[1], fakeIr.transmissions[6].second)

        assertEquals(Status.Launching, statuses.first())
        assertEquals(Status.Done, statuses.last())
    }

    @Test
    fun socketReceivesHexWithoutClientClosingWriteAndTriggersIrSend() = runBlocking {
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val received = mutableListOf<Pair<String, Int>>()
        try {
            server.start(this, port = 0, host = "127.0.0.1") { sourceName, firmware, _ ->
                received.add(sourceName to firmware.byteCount)
                HexReceiveResult.Sent
            }
            val listening = server.state.value as SocketServerState.Listening
            val response = sendTcp(listening.port, validHex, closeWrite = false)

            assertEquals(1, received.size)
            assertEquals(4, received[0].second)
            assertTrue("Unexpected response: $response", response.contains("OK: Received 4 B (2 pages), sending..."))
            assertTrue("Unexpected response: $response", response.contains("OK: Sent over IR"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun socketHeaderSelectsNrf24AndTheDeviceId() = runBlocking {
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val targets = mutableListOf<Rf24Target?>()
        try {
            server.start(this, port = 0, host = "127.0.0.1") { _, firmware, target ->
                assertEquals(4, firmware.byteCount)
                targets.add(target)
                HexReceiveResult.Verified
            }
            val port = (server.state.value as SocketServerState.Listening).port
            val withId = sendTcp(port, "RF24ID:0x0102\n$validHex", closeWrite = false)
            val byHand = sendTcp(port, "rf24id:\n$validHex", closeWrite = false)

            assertEquals(listOf(Rf24Target(0x0102), Rf24Target(null)), targets)
            assertTrue(withId, withId.contains("OK: Sent over NRF24"))
            assertTrue(byHand, byHand.contains("OK: Sent over NRF24"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun socketRejectsABadDeviceId() = runBlocking {
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        var called = false
        try {
            server.start(this, port = 0, host = "127.0.0.1") { _, _, _ ->
                called = true
                HexReceiveResult.Verified
            }
            val port = (server.state.value as SocketServerState.Listening).port
            val response = sendTcp(port, "RF24ID:0x0001\n$validHex", closeWrite = true)

            assertEquals(false, called)
            assertTrue(response, response.startsWith("ERROR:"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun socketRejectsInvalidHex() = runBlocking {
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        var called = false
        try {
            server.start(this, port = 0, host = "127.0.0.1") { _, _, _ ->
                called = true
                HexReceiveResult.Sent
            }
            val listening = server.state.value as SocketServerState.Listening
            val response = sendTcp(listening.port, "not-a-hex-file\n", closeWrite = true)

            assertEquals(false, called)
            assertTrue("Expected ERROR response, got: $response", response.startsWith("ERROR:"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun socketReturnsBusyErrorWhenRejected() = runBlocking {
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        try {
            server.start(this, port = 0, host = "127.0.0.1") { _, _, _ ->
                HexReceiveResult.Rejected("A transfer is already in progress")
            }
            val listening = server.state.value as SocketServerState.Listening
            val response = sendTcp(listening.port, validHex, closeWrite = true)

            assertTrue("Expected busy error, got: $response", response.contains("ERROR: A transfer is already in progress"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun koinResolvesIrSenderAndSocketServer() {
        val fakeIr = FakeIrTransmitter()
        val koinApp = startKoin {
            modules(
                module {
                    single<IrTransmitter> { fakeIr }
                    single { IrHexSender(get()) }
                    factory { HexSocketServer() }
                }
            )
        }
        try {
            val sender = koinApp.koin.get<IrHexSender>()
            val socketServer = koinApp.koin.get<HexSocketServer>()
            assertTrue(sender.hasEmitter)
            assertEquals(SocketServerState.Stopped, socketServer.state.value)
        } finally {
            stopKoin()
        }
    }

    private suspend fun sendTcp(port: Int, payload: String, closeWrite: Boolean): String =
        withContext(Dispatchers.IO) {
            val selector = SelectorManager(Dispatchers.IO)
            try {
                aSocket(selector).tcp().connect("127.0.0.1", port).use { client ->
                    val write = client.openWriteChannel(autoFlush = true)
                    val read = client.openReadChannel()
                    write.writeStringUtf8(payload)
                    if (closeWrite) {
                        write.flushAndClose()
                    }
                    read.readBuffer().readString()
                }
            } finally {
                selector.close()
            }
        }
}
