package cz.goedel.irsendhex

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import cz.goedel.irsendhex.db.ProgramDatabase
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.IrHexSender
import cz.goedel.irsendhex.ir.IrTransmitter
import cz.goedel.irsendhex.ir.Page
import cz.goedel.irsendhex.nrf24.Clock
import cz.goedel.irsendhex.nrf24.DeviceLog
import cz.goedel.irsendhex.nrf24.FirmwareLink
import cz.goedel.irsendhex.nrf24.FrameProtocol
import cz.goedel.irsendhex.nrf24.LogScanner
import cz.goedel.irsendhex.nrf24.TransferRepository
import cz.goedel.irsendhex.nrf24.Uploader
import cz.goedel.irsendhex.service.IrServiceController
import cz.goedel.irsendhex.service.IrSessionController
import cz.goedel.irsendhex.socket.HexSocketServer
import cz.goedel.irsendhex.socket.SocketServerState
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IrSessionControllerTest {
    private class FakeSettingsRepository(
        initial: Settings = Settings(rounds = 1, gapMs = 10, socketPort = 0),
        private var selectedDeviceId: Long? = null,
    ) : SettingsRepository {
        private var current = initial
        override fun load(): Settings = current
        override fun save(settings: Settings) {
            current = settings
        }

        override fun loadSelectedDeviceId(): Long? = selectedDeviceId
        override fun saveSelectedDeviceId(deviceId: Long?) {
            selectedDeviceId = deviceId
        }
    }

    private class FakeServiceController : IrServiceController {
        @Volatile
        var running = false
            private set

        @Volatile
        var startCount = 0
            private set

        @Volatile
        var stopCount = 0
            private set

        override fun start() {
            startCount += 1
            running = true
        }

        override fun stop() {
            stopCount += 1
            running = false
        }
    }

    private class FakeIrTransmitter(
        override val hasEmitter: Boolean = true,
        private val onTransmit: () -> Unit = {},
    ) : IrTransmitter {
        @Volatile
        var transmitCalls = 0
            private set

        override fun transmit(carrierHz: Int, pattern: IntArray) {
            transmitCalls += 1
            onTransmit()
        }
    }

    /** The NRF24 side of the controller with a link that records what would go on air. */
    private class Rf24Parts(scope: CoroutineScope, clock: () -> Long) {
        class FakeLink : FirmwareLink {
            val sent = mutableListOf<ByteArray>()
            var ack: (Int) -> Unit = {}
            override fun start(payload: ByteArray): Boolean {
                sent += payload
                return true
            }

            override fun send(payload: ByteArray) {
                sent += payload
            }

            override fun close() = Unit
        }

        class FakeScanner : LogScanner {
            override fun start(onData: (ByteArray) -> Unit, onError: (String) -> Unit) = true
            override fun stop() = Unit
        }

        val link = FakeLink()
        val repository = TransferRepository()
        val uploader = Uploader(repository, { onAck, _ -> link.also { it.ack = onAck } }, scope, Clock(clock))
        val deviceLog = DeviceLog(repository, FakeScanner(), scope, Clock(clock))
    }

    private val rf24 = Rf24Parts(CoroutineScope(SupervisorJob() + Dispatchers.Default)) { System.nanoTime() / 1_000_000 }

    private fun repositories(
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Pair<ProgramRepository, DeviceRepository> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ProgramDatabase.Schema.create(driver)
        val db = ProgramDatabase(driver)
        return ProgramRepository(db, ioDispatcher = ioDispatcher) to DeviceRepository(db, ioDispatcher = ioDispatcher)
    }

    private fun sampleFirmware(): Firmware {
        val image = ByteArray(128) { 0xFF.toByte() }
        ("APPINFO1" + "demo".padEnd(16, '\u0000') + "1.0".padEnd(8, '\u0000'))
            .toByteArray().copyInto(image, 0)
        return Firmware(
            pages = listOf(
                Page(0, image.copyOfRange(0, 64)),
                Page(64, image.copyOfRange(64, 128)),
            ),
            byteCount = 128,
        )
    }

    @Test
    fun socketServerLifecycleControlsForegroundService() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val service = FakeServiceController()
        val (programRepo, deviceRepo) = repositories()
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = IrSessionController(
            settingsRepository = FakeSettingsRepository(),
            fileReader = { error("unused") },
            irHexSender = IrHexSender(FakeIrTransmitter(), elapsedRealtimeMs = { 0L }),
            socketServer = server,
            programRepository = programRepo,
            deviceRepository = deviceRepo,
            serviceController = service,
            rf24Uploader = rf24.uploader,
            rf24Repository = rf24.repository,
            deviceLog = rf24.deviceLog,
            mainDispatcher = Dispatchers.Default,
            ioDispatcher = Dispatchers.IO,
            externalScope = scope,
        )

        try {
            controller.startSocketServer(port = 0)
            val listening = withTimeout(5.seconds) {
                controller.socketState.first { it is SocketServerState.Listening } as SocketServerState.Listening
            }

            assertTrue(controller.shouldKeepAlive.value)
            assertTrue(service.running)

            val startsBefore = service.startCount
            // A repeated call on activity recreation must not restart the running server.
            controller.startSocketServerIfIdle(port = 0)
            assertEquals(listening.port, (controller.socketState.value as SocketServerState.Listening).port)
            assertEquals(startsBefore, service.startCount)

            controller.stopSocketServer()
            withTimeout(5.seconds) {
                controller.socketState.first { it == SocketServerState.Stopped }
                controller.shouldKeepAlive.first { !it }
            }

            assertFalse(service.running)
        } finally {
            server.close()
            scope.cancel()
        }
    }

    @Test
    fun irSendWithoutSocketStartsAndStopsForegroundService() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val service = FakeServiceController()
        val (programRepo, deviceRepo) = repositories(ioDispatcher = dispatcher)
        assertTrue(programRepo.save(LoadedFile("demo.hex", sampleFirmware())))
        val storedId = programRepo.programs.first().single().id

        val transmitter = FakeIrTransmitter()
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = IrSessionController(
            settingsRepository = FakeSettingsRepository(),
            fileReader = { error("unused") },
            irHexSender = IrHexSender(transmitter, ioDispatcher = dispatcher, elapsedRealtimeMs = { testScheduler.currentTime }),
            socketServer = server,
            programRepository = programRepo,
            deviceRepository = deviceRepo,
            serviceController = service,
            rf24Uploader = rf24.uploader,
            rf24Repository = rf24.repository,
            deviceLog = rf24.deviceLog,
            mainDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            externalScope = scope,
        )

        try {
            controller.select(storedId)
            advanceUntilIdle()
            assertFalse(service.running)

            controller.send()
            assertTrue(controller.shouldKeepAlive.value)
            assertTrue(service.running)

            advanceUntilIdle()

            assertEquals(Status.Done, controller.status.value)
            assertTrue(transmitter.transmitCalls > 0)
            assertFalse(controller.shouldKeepAlive.value)
            assertFalse(service.running)
        } finally {
            server.close()
            scope.cancel()
        }
    }

    @Test
    fun irSendWithSocketListeningKeepsForegroundServiceAliveAfterDone() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val service = FakeServiceController()
        val (programRepo, deviceRepo) = repositories()
        assertTrue(programRepo.save(LoadedFile("demo.hex", sampleFirmware())))
        val storedId = programRepo.programs.first().single().id

        val transmitter = FakeIrTransmitter()
        // Disable real waiting with gapMs = 0 and an instant clock (airMs -> 0)
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = IrSessionController(
            settingsRepository = FakeSettingsRepository(Settings(rounds = 1, gapMs = 0, bitUs = 10, socketPort = 0)),
            fileReader = { error("unused") },
            irHexSender = IrHexSender(transmitter, elapsedRealtimeMs = { 10_000L }),
            socketServer = server,
            programRepository = programRepo,
            deviceRepository = deviceRepo,
            serviceController = service,
            rf24Uploader = rf24.uploader,
            rf24Repository = rf24.repository,
            deviceLog = rf24.deviceLog,
            mainDispatcher = Dispatchers.Default,
            ioDispatcher = Dispatchers.IO,
            externalScope = scope,
        )

        try {
            controller.startSocketServer(port = 0)
            withTimeout(5.seconds) {
                controller.socketState.first { it is SocketServerState.Listening }
            }
            controller.select(storedId)
            withTimeout(5.seconds) {
                controller.file.first { it != null }
            }
            assertTrue(service.running)

            controller.send()
            withTimeout(5.seconds) {
                controller.status.first { it == Status.Done }
            }

            assertTrue(transmitter.transmitCalls > 0)
            assertTrue(controller.shouldKeepAlive.value)
            assertTrue(service.running)
            assertEquals(0, service.stopCount)

            controller.stopAll()
            withTimeout(5.seconds) {
                controller.socketState.first { it == SocketServerState.Stopped }
                controller.shouldKeepAlive.first { !it }
            }

            assertFalse(service.running)
        } finally {
            server.close()
            scope.cancel()
        }
    }

    @Test
    fun stopAllCancelsActiveSendAndStopsSocketAndService() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val service = FakeServiceController()
        val (programRepo, deviceRepo) = repositories()
        assertTrue(programRepo.save(LoadedFile("demo.hex", sampleFirmware())))
        val storedId = programRepo.programs.first().single().id

        val firstTransmitStarted = CompletableDeferred<Unit>()
        val transmitter = FakeIrTransmitter(onTransmit = { firstTransmitStarted.complete(Unit) })
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = IrSessionController(
            settingsRepository = FakeSettingsRepository(Settings(rounds = 3, gapMs = 50, socketPort = 0)),
            fileReader = { error("unused") },
            irHexSender = IrHexSender(transmitter, elapsedRealtimeMs = System::currentTimeMillis),
            socketServer = server,
            programRepository = programRepo,
            deviceRepository = deviceRepo,
            serviceController = service,
            rf24Uploader = rf24.uploader,
            rf24Repository = rf24.repository,
            deviceLog = rf24.deviceLog,
            mainDispatcher = Dispatchers.Default,
            ioDispatcher = Dispatchers.IO,
            externalScope = scope,
        )

        try {
            controller.startSocketServer(port = 0)
            withTimeout(5.seconds) {
                controller.socketState.first { it is SocketServerState.Listening }
            }
            controller.select(storedId)
            withTimeout(5.seconds) {
                controller.file.first { it != null }
            }

            controller.send()
            withTimeout(5.seconds) { firstTransmitStarted.await() }
            assertTrue(controller.sending)

            controller.stopAll()
            withTimeout(5.seconds) {
                controller.status.first { it == Status.Cancelled }
                controller.socketState.first { it == SocketServerState.Stopped }
                controller.shouldKeepAlive.first { !it }
            }

            assertFalse(service.running)
        } finally {
            server.close()
            scope.cancel()
        }
    }

    @Test
    fun selectingDeviceAppliesConfigSyncsEditsAndRecordsLastUploadedProgram() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val service = FakeServiceController()
        val settingsRepo = FakeSettingsRepository(Settings(socketPort = 6666))
        val (programRepo, deviceRepo) = repositories(ioDispatcher = dispatcher)

        assertTrue(programRepo.save(LoadedFile("demo.hex", sampleFirmware())))
        val storedProgramId = programRepo.programs.first().single().id

        val deviceConfig = Settings(
            carrierHz = 36_000,
            rounds = 2,
            gapMs = 35,
            bitUs = 485,
            startSymbol = "1C97",
        )
        val deviceId = deviceRepo.create(
            name = "Garage Lamp",
            photoPath = "/tmp/lamp.jpg",
            config = deviceConfig,
        )
        val device = deviceRepo.getById(deviceId)!!

        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = IrSessionController(
            settingsRepository = settingsRepo,
            fileReader = { error("unused") },
            irHexSender = IrHexSender(FakeIrTransmitter(), ioDispatcher = dispatcher, elapsedRealtimeMs = { testScheduler.currentTime }),
            socketServer = server,
            programRepository = programRepo,
            deviceRepository = deviceRepo,
            serviceController = service,
            rf24Uploader = rf24.uploader,
            rf24Repository = rf24.repository,
            deviceLog = rf24.deviceLog,
            mainDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            clockMs = { 1_765_600_000_000L },
            externalScope = scope,
        )

        try {
            // Selecting device applies its config while preserving global socketPort.
            controller.selectDevice(device)
            assertEquals(deviceId, controller.selectedDeviceId.value)
            assertEquals(deviceId, settingsRepo.loadSelectedDeviceId())
            assertEquals(36_000, controller.settings.value.carrierHz)
            assertEquals(485, controller.settings.value.bitUs)
            assertEquals("1C97", controller.settings.value.startSymbol)
            assertEquals(6666, controller.settings.value.socketPort)

            // Updating settings while device is active syncs back to the device record.
            controller.updateSettings(controller.settings.value.copy(bitUs = 515, startSymbol = "28BB"))
            advanceUntilIdle()
            val afterConfigSync = deviceRepo.getById(deviceId)!!
            assertEquals(515, afterConfigSync.bitUs)
            assertEquals("28BB", afterConfigSync.startSymbol)

            // Uploading firmware records the last uploaded program on the active device.
            controller.select(storedProgramId)
            advanceUntilIdle()
            controller.send()
            advanceUntilIdle()

            assertEquals(Status.Done, controller.status.value)
            val afterUpload = deviceRepo.getById(deviceId)!!
            assertEquals(storedProgramId, afterUpload.lastProgramId)
            assertEquals("demo 1.0", afterUpload.lastProgramName)
            assertEquals(1_765_600_000_000L, afterUpload.lastProgramUploadedAt)
        } finally {
            server.close()
            scope.cancel()
        }
    }

    /** A program an NRF24 chip accepts: rjmp at 0, an APPINFO1 description, 40 bytes in all. */
    private fun nrf24Firmware(): Firmware {
        val page = ByteArray(64) { 0xFF.toByte() }
        byteArrayOf(0x00, 0xC0.toByte()).copyInto(page, 0)
        ("APPINFO1" + "nrf24 demo".padEnd(16, 0.toChar()) + "1.0".padEnd(8, 0.toChar())).toByteArray().copyInto(page, 2)
        page.fill(0x11, 34, 40)
        return Firmware(listOf(Page(0, page)), byteCount = 40)
    }

    private fun TestScope.nrf24Controller(
        dispatcher: CoroutineDispatcher,
        scope: CoroutineScope,
        parts: Rf24Parts,
        programRepo: ProgramRepository,
        deviceRepo: DeviceRepository,
        settings: Settings,
        service: FakeServiceController,
        transmitter: FakeIrTransmitter,
        server: HexSocketServer,
    ) = IrSessionController(
        settingsRepository = FakeSettingsRepository(settings),
        fileReader = { error("unused") },
        irHexSender = IrHexSender(transmitter, ioDispatcher = dispatcher, elapsedRealtimeMs = { testScheduler.currentTime }),
        socketServer = server,
        programRepository = programRepo,
        deviceRepository = deviceRepo,
        serviceController = service,
        rf24Uploader = parts.uploader,
        rf24Repository = parts.repository,
        deviceLog = parts.deviceLog,
        mainDispatcher = dispatcher,
        ioDispatcher = dispatcher,
        externalScope = scope,
    )

    @Test
    fun nrf24UploadReportsBlocksAndKeepsTheServiceAliveUntilVerified() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val parts = Rf24Parts(scope) { testScheduler.currentTime }
        val service = FakeServiceController()
        val (programRepo, deviceRepo) = repositories(ioDispatcher = dispatcher)
        assertTrue(programRepo.save(LoadedFile("nrf.hex", nrf24Firmware())))
        val storedId = programRepo.programs.first().single().id
        val transmitter = FakeIrTransmitter(hasEmitter = false)
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = nrf24Controller(
            dispatcher, scope, parts, programRepo, deviceRepo,
            Settings(transport = Transport.NRF24, socketPort = 0), service, transmitter, server,
        )
        try {
            controller.select(storedId)
            advanceUntilIdle()

            // no IR emitter is needed for NRF24
            controller.send()
            runCurrent()
            assertEquals(Status.Launching, controller.status.value)
            assertTrue(service.running)
            assertEquals(1, parts.link.sent.size)

            parts.link.ack(0)
            runCurrent()
            assertEquals(Status.Sending(Progress(1, 1, 1, 3, Transport.NRF24)), controller.status.value)
            parts.link.ack(1)
            parts.link.ack(2)
            parts.link.ack(FrameProtocol.INDEX_FINAL)
            advanceUntilIdle()

            assertEquals(Status.Done, controller.status.value)
            assertEquals(0, transmitter.transmitCalls)
            assertEquals(FrameProtocol.frames(FrameProtocol.image(nrf24Firmware())).size, parts.link.sent.size)
            assertFalse(service.running)
        } finally {
            server.close()
            scope.cancel()
        }
    }

    @Test
    fun nrf24RejectsAProgramThatIsNotAnAttinyImage() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val parts = Rf24Parts(scope) { testScheduler.currentTime }
        val (programRepo, deviceRepo) = repositories(ioDispatcher = dispatcher)
        assertTrue(programRepo.save(LoadedFile("demo.hex", sampleFirmware())))
        val storedId = programRepo.programs.first().single().id
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = nrf24Controller(
            dispatcher, scope, parts, programRepo, deviceRepo,
            Settings(transport = Transport.NRF24, socketPort = 0), FakeServiceController(), FakeIrTransmitter(), server,
        )
        try {
            controller.select(storedId)
            advanceUntilIdle()
            controller.send()
            advanceUntilIdle()

            val status = controller.status.value as Status.Error
            assertTrue(status.message, "rjmp" in status.message)
            assertTrue(parts.link.sent.isEmpty())
        } finally {
            server.close()
            scope.cancel()
        }
    }

    @Test
    fun deviceLogKeepsTheServiceAlive() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val parts = Rf24Parts(scope) { testScheduler.currentTime }
        val service = FakeServiceController()
        val (programRepo, deviceRepo) = repositories(ioDispatcher = dispatcher)
        val server = HexSocketServer(addressProvider = { listOf("127.0.0.1") })
        val controller = nrf24Controller(
            dispatcher, scope, parts, programRepo, deviceRepo,
            Settings(socketPort = 0), service, FakeIrTransmitter(), server,
        )
        try {
            runCurrent()
            controller.setDeviceLog(true)
            runCurrent()
            assertTrue(controller.deviceLogEnabled.value)
            assertTrue(service.running)

            controller.setDeviceLog(false)
            runCurrent()
            assertFalse(service.running)
        } finally {
            server.close()
            scope.cancel()
        }
    }
}
