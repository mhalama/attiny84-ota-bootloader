package cz.goedel.irsendhex.service

import android.net.Uri
import cz.goedel.irsendhex.Device
import cz.goedel.irsendhex.DeviceRepository
import cz.goedel.irsendhex.HexFileLoader
import cz.goedel.irsendhex.LoadedFile
import cz.goedel.irsendhex.ProgramRepository
import cz.goedel.irsendhex.Settings
import cz.goedel.irsendhex.Transport
import cz.goedel.irsendhex.Progress
import cz.goedel.irsendhex.SettingsRepository
import cz.goedel.irsendhex.Status
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.IrHexSender
import cz.goedel.irsendhex.nrf24.DeviceLog
import cz.goedel.irsendhex.nrf24.FrameProtocol
import cz.goedel.irsendhex.nrf24.TransferRepository
import cz.goedel.irsendhex.nrf24.TransferState
import cz.goedel.irsendhex.nrf24.Uploader
import cz.goedel.irsendhex.socket.HexReceiveResult
import cz.goedel.irsendhex.socket.HexSocketServer
import cz.goedel.irsendhex.socket.Rf24Target
import cz.goedel.irsendhex.socket.SocketServerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service lifecycle control, separated for easy unit testing.
 */
interface IrServiceController {
    fun start()
    fun stop()
}

/**
 * Application-wide manager of the running TCP socket server, the IR or NRF24 transfer and the device log.
 * Lives independently of MainActivity / MainViewModel so that the transfer and the
 * server survive the screen turning off, going to the background and activity recreation.
 */
class IrSessionController(
    private val settingsRepository: SettingsRepository,
    private val fileReader: HexFileLoader,
    private val irHexSender: IrHexSender,
    private val socketServer: HexSocketServer,
    private val programRepository: ProgramRepository,
    private val deviceRepository: DeviceRepository,
    private val serviceController: IrServiceController,
    private val rf24Uploader: Uploader,
    private val rf24Repository: TransferRepository,
    private val deviceLog: DeviceLog,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
    externalScope: CoroutineScope? = null,
) {
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(SupervisorJob() + mainDispatcher)

    private var sendJob: Job? = null
    private var loadJob: Job? = null
    private var storeJob: Job? = null
    private var socketJob: Job? = null

    private var socketDesired: Boolean = false
    private var sendingActive: Boolean = false

    val hasEmitter: Boolean = irHexSender.hasEmitter

    /** The log (transfers of both kinds and the messages of the chips) and the NRF24 transfer state. */
    val rf24State: StateFlow<TransferState> = rf24Repository.state
    val deviceLogEnabled: StateFlow<Boolean> = deviceLog.enabled
    val socketState: StateFlow<SocketServerState> = socketServer.state

    private val _settings = MutableStateFlow(settingsRepository.load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _selectedDeviceId = MutableStateFlow(settingsRepository.loadSelectedDeviceId())
    val selectedDeviceId: StateFlow<Long?> = _selectedDeviceId.asStateFlow()

    private val _file = MutableStateFlow<LoadedFile?>(null)
    val file: StateFlow<LoadedFile?> = _file.asStateFlow()

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _databaseError = MutableStateFlow<String?>(null)
    val databaseError: StateFlow<String?> = _databaseError.asStateFlow()

    private val _shouldKeepAlive = MutableStateFlow(false)
    val shouldKeepAlive: StateFlow<Boolean> = _shouldKeepAlive.asStateFlow()

    private val _notificationRefreshCounter = MutableStateFlow(0)
    val notificationRefreshCounter: StateFlow<Int> = _notificationRefreshCounter.asStateFlow()

    val sending: Boolean
        get() = _status.value is Status.Launching || _status.value is Status.Sending

    init {
        restoreSelectedDeviceConfig()
        // the service keeps the BLE scan alive; the log also switches itself off when scanning fails
        scope.launch(mainDispatcher) { deviceLog.enabled.drop(1).collect { updateKeepAlive() } }
    }

    /** Switches the listening for the messages of the chips (BLE scanning) on or off. */
    fun setDeviceLog(enabled: Boolean) {
        if (enabled) deviceLog.enable() else deviceLog.disable()
    }

    fun clearLog() = rf24Repository.update { it.copy(log = emptyList()) }

    private fun restoreSelectedDeviceConfig() {
        val deviceId = _selectedDeviceId.value ?: return
        scope.launch(mainDispatcher) {
            try {
                val device = deviceRepository.getById(deviceId)
                if (device != null) {
                    val merged = device.toSettings(_settings.value)
                    _settings.value = merged
                    settingsRepository.save(merged)
                } else {
                    clearSelectedDevice()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep loaded preferences if DB lookup fails during startup.
            }
        }
    }

    fun updateSettings(new: Settings) {
        _settings.value = new
        settingsRepository.save(new)
        val activeDeviceId = _selectedDeviceId.value
        if (activeDeviceId != null && new.startSymbolValue != null) {
            scope.launch(mainDispatcher) {
                try {
                    deviceRepository.updateConfig(activeDeviceId, new)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _databaseError.value = e.message ?: e.toString()
                }
            }
        }
    }

    /** Activates a saved device and applies its IR configuration to the programming tab. */
    fun selectDevice(device: Device) {
        if (sending) return
        _selectedDeviceId.value = device.id
        settingsRepository.saveSelectedDeviceId(device.id)
        val merged = device.toSettings(_settings.value)
        _settings.value = merged
        settingsRepository.save(merged)
    }

    /** Activates a device and optionally loads its last uploaded program from the database. */
    fun selectDevice(device: Device, loadLastProgram: Boolean) {
        selectDevice(device)
        if (loadLastProgram && device.lastProgramId != null && !sending) {
            select(device.lastProgramId)
        }
    }

    /** Detaches the active device while keeping current standalone settings. */
    fun clearSelectedDevice() {
        if (sending) return
        _selectedDeviceId.value = null
        settingsRepository.saveSelectedDeviceId(null)
    }

    /** Synchronizes settings when the currently selected device is edited in the Devices tab. */
    fun onDeviceUpdated(device: Device) {
        if (_selectedDeviceId.value == device.id && !sending) {
            val merged = device.toSettings(_settings.value)
            _settings.value = merged
            settingsRepository.save(merged)
        }
    }

    /** Clears active selection if the selected device was deleted. */
    fun onDeviceDeleted(deviceId: Long) {
        if (_selectedDeviceId.value == deviceId) {
            _selectedDeviceId.value = null
            settingsRepository.saveSelectedDeviceId(null)
        }
    }

    fun startSocketServer(port: Int = _settings.value.socketPort) {
        socketJob?.cancel()
        socketDesired = true
        updateKeepAlive()
        socketJob = scope.launch(mainDispatcher) {
            socketServer.start(
                scope = scope,
                port = port,
                onHexReceived = ::handleSocketHex,
            )
            if (socketServer.state.value !is SocketServerState.Listening) {
                socketDesired = false
                updateKeepAlive()
            }
        }
    }

    fun startSocketServerIfIdle(port: Int = _settings.value.socketPort) {
        if (socketDesired || socketState.value is SocketServerState.Listening || sending) return
        startSocketServer(port)
    }

    fun stopSocketServer() {
        socketJob?.cancel()
        socketDesired = false
        socketJob = scope.launch(mainDispatcher) {
            socketServer.stop()
            updateKeepAlive()
        }
    }

    fun open(uri: Uri) {
        if (sending) return
        loadJob?.cancel()
        _file.value = null
        _status.value = Status.Idle
        loadJob = scope.launch(mainDispatcher) {
            try {
                val loaded = withContext(ioDispatcher) { fileReader.read(uri) }
                _file.value = loaded
                store(loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _status.value = Status.Error(e.message ?: e.toString())
            }
        }
    }

    /** Prepares a program from the database for sending, the same way as an opened file. */
    fun select(id: Long) {
        if (sending) return
        loadJob?.cancel()
        _file.value = null
        _status.value = Status.Idle
        _databaseError.value = null
        loadJob = scope.launch(mainDispatcher) {
            try {
                _file.value = programRepository.load(id) ?: error("The program is no longer in the database")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _status.value = Status.Error(e.message ?: e.toString())
            }
        }
    }

    fun send() {
        val loaded = _file.value ?: return
        val config = _settings.value
        if (sendJob?.isActive == true || problemWith(config, null) != null) return
        launchSend(loaded, config, rf24TargetOf(config, null))
    }

    /** Where to send over NRF24, or null for IR: the client's request wins over the selected transport. */
    private fun rf24TargetOf(config: Settings, requested: Rf24Target?): Rf24Target? = requested
        ?: if (config.transport == Transport.NRF24) {
            Rf24Target(FrameProtocol.parseDeviceId(config.rf24DeviceId))
        } else {
            null
        }

    /** Why the program cannot be sent the way [requested] and [config] say, or null. */
    private fun problemWith(config: Settings, requested: Rf24Target?): String? = when {
        requested != null || config.transport == Transport.NRF24 ->
            if (requested == null && !config.rf24DeviceIdValid) "Invalid NRF24 device ID" else null
        !hasEmitter -> "This phone has no IR emitter."
        config.startSymbolValue == null -> "Invalid START symbol"
        else -> null
    }

    fun cancelSend() {
        sendJob?.cancel()
    }

    /** Stops the active IR transfer and the TCP socket server and ends the foreground service. */
    fun stopAll() {
        sendJob?.cancel()
        socketJob?.cancel()
        deviceLog.disable()
        socketDesired = false
        sendingActive = false
        socketJob = scope.launch(mainDispatcher) {
            socketServer.stop()
            updateKeepAlive()
        }
    }

    fun requestNotificationRefresh() {
        _notificationRefreshCounter.value += 1
    }

    /** Saving is independent of sending; a database error must not block it. */
    private fun store(loaded: LoadedFile) {
        _databaseError.value = null
        storeJob = scope.launch(mainDispatcher) {
            try {
                programRepository.save(loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _databaseError.value = e.message ?: e.toString()
            }
        }
    }

    private suspend fun handleSocketHex(
        sourceName: String,
        firmware: Firmware,
        requested: Rf24Target?,
    ): HexReceiveResult {
        val deferred = withContext(mainDispatcher) {
            if (sendJob?.isActive == true) {
                return@withContext CompletableDeferred<HexReceiveResult>(
                    HexReceiveResult.Rejected("A transfer is already in progress")
                )
            }
            loadJob?.cancel()
            val loaded = LoadedFile(sourceName, firmware)
            _file.value = loaded
            store(loaded)
            val config = _settings.value
            val problem = problemWith(config, requested)
            if (problem != null) {
                _status.value = Status.Error(problem)
                return@withContext CompletableDeferred<HexReceiveResult>(
                    HexReceiveResult.Rejected(problem)
                )
            }
            launchSend(loaded, config, rf24TargetOf(config, requested))
        }
        return deferred.await()
    }

    private fun launchSend(
        loaded: LoadedFile,
        config: Settings,
        rf24: Rf24Target?,
    ): CompletableDeferred<HexReceiveResult> {
        val result = CompletableDeferred<HexReceiveResult>()
        val targetDeviceId = _selectedDeviceId.value
        _status.value = Status.Launching
        sendingActive = true
        updateKeepAlive()
        sendJob = scope.launch(mainDispatcher) {
            try {
                val what = loaded.appInfo?.let { "${it.name} ${it.version}" } ?: loaded.name
                if (rf24 == null) {
                    rf24Repository.log("IR: sending $what")
                    irHexSender.send(loaded.firmware, config) { newStatus ->
                        _status.value = newStatus
                    }
                    rf24Repository.log("IR: sent $what (one-way, the result is not known)")
                } else {
                    rf24Repository.log("NRF24: uploading $what")
                    sendOverNrf24(loaded, rf24)
                    _status.value = Status.Done
                }
                if (targetDeviceId != null) {
                    recordUploadOnDevice(targetDeviceId, loaded)
                }
                result.complete(if (rf24 == null) HexReceiveResult.Sent else HexReceiveResult.Verified)
            } catch (e: CancellationException) {
                _status.value = Status.Cancelled
                result.complete(HexReceiveResult.Cancelled)
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e.toString()
                if (rf24 == null) rf24Repository.log("IR: failed: $msg")
                _status.value = Status.Error(msg)
                result.complete(HexReceiveResult.Rejected(msg))
            } finally {
                sendingActive = false
                updateKeepAlive()
            }
        }
        return result
    }

    /**
     * Uploads over NRF24 and returns once the chip has verified the CRC of the whole program.
     * The uploader belongs to the main thread, which is where the controller scope runs.
     */
    private suspend fun sendOverNrf24(loaded: LoadedFile, target: Rf24Target) {
        val image = FrameProtocol.image(loaded.firmware)
        FrameProtocol.validate(image)?.let { throw IllegalArgumentException(it) }
        val outcome = rf24Uploader.start(image, target.deviceId)
            ?: throw IllegalStateException("An upload is already running.")
        val progress = scope.launch(mainDispatcher) {
            rf24Repository.state.collect { upload ->
                if (!upload.running) return@collect
                _status.value = if (upload.block == 0) {
                    Status.Launching
                } else {
                    Status.Sending(Progress(1, 1, upload.block, upload.blockCount, Transport.NRF24))
                }
            }
        }
        try {
            val done = outcome.await()
            check(done.success) { done.message }
        } finally {
            progress.cancel()
            rf24Uploader.cancel() // does nothing when the upload has finished
        }
    }

    private suspend fun recordUploadOnDevice(deviceId: Long, loaded: LoadedFile) {
        try {
            storeJob?.join()
            val info = loaded.appInfo
            val programId = info?.let { programRepository.findId(it.name, it.version) }
            val programName = info?.let { "${it.name} ${it.version}" } ?: loaded.name
            deviceRepository.recordLastProgram(
                id = deviceId,
                programId = programId,
                programName = programName,
                uploadedAt = clockMs(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _databaseError.value = e.message ?: e.toString()
        }
    }

    private fun updateKeepAlive() {
        val keep = socketDesired || sendingActive || deviceLog.enabled.value
        _shouldKeepAlive.value = keep
        if (keep) {
            serviceController.start()
        } else {
            serviceController.stop()
        }
    }
}
