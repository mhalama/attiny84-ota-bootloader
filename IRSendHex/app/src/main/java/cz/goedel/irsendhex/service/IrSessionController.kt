package cz.goedel.irsendhex.service

import android.net.Uri
import cz.goedel.irsendhex.HexFileLoader
import cz.goedel.irsendhex.LoadedFile
import cz.goedel.irsendhex.ProgramRepository
import cz.goedel.irsendhex.Settings
import cz.goedel.irsendhex.SettingsRepository
import cz.goedel.irsendhex.Status
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.IrHexSender
import cz.goedel.irsendhex.socket.HexReceiveResult
import cz.goedel.irsendhex.socket.HexSocketServer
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
 * Application-wide manager of the running TCP socket server and IR transfer.
 * Lives independently of MainActivity / MainViewModel so that the transfer and the
 * server survive the screen turning off, going to the background and activity recreation.
 */
class IrSessionController(
    private val settingsRepository: SettingsRepository,
    private val fileReader: HexFileLoader,
    private val irHexSender: IrHexSender,
    private val socketServer: HexSocketServer,
    private val programRepository: ProgramRepository,
    private val serviceController: IrServiceController,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    externalScope: CoroutineScope? = null,
) {
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(SupervisorJob() + mainDispatcher)

    private var sendJob: Job? = null
    private var loadJob: Job? = null
    private var socketJob: Job? = null

    private var socketDesired: Boolean = false
    private var sendingActive: Boolean = false

    val hasEmitter: Boolean = irHexSender.hasEmitter
    val socketState: StateFlow<SocketServerState> = socketServer.state

    private val _settings = MutableStateFlow(settingsRepository.load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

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

    fun updateSettings(new: Settings) {
        _settings.value = new
        settingsRepository.save(new)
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
        val firmware = _file.value?.firmware ?: return
        val config = _settings.value
        if (!hasEmitter || config.startSymbolValue == null || sendJob?.isActive == true) return
        launchSend(firmware, config)
    }

    fun cancelSend() {
        sendJob?.cancel()
    }

    /** Stops the active IR transfer and the TCP socket server and ends the foreground service. */
    fun stopAll() {
        sendJob?.cancel()
        socketJob?.cancel()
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
        scope.launch(mainDispatcher) {
            try {
                programRepository.save(loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _databaseError.value = e.message ?: e.toString()
            }
        }
    }

    private suspend fun handleSocketHex(sourceName: String, firmware: Firmware): HexReceiveResult {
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
            if (!hasEmitter) {
                val msg = "This phone has no IR emitter."
                _status.value = Status.Error(msg)
                return@withContext CompletableDeferred<HexReceiveResult>(
                    HexReceiveResult.Rejected(msg)
                )
            }
            if (config.startSymbolValue == null) {
                val msg = "Invalid START symbol"
                _status.value = Status.Error(msg)
                return@withContext CompletableDeferred<HexReceiveResult>(
                    HexReceiveResult.Rejected(msg)
                )
            }
            launchSend(firmware, config)
        }
        return deferred.await()
    }

    private fun launchSend(firmware: Firmware, config: Settings): CompletableDeferred<HexReceiveResult> {
        val result = CompletableDeferred<HexReceiveResult>()
        _status.value = Status.Launching
        sendingActive = true
        updateKeepAlive()
        sendJob = scope.launch(mainDispatcher) {
            try {
                irHexSender.send(firmware, config) { newStatus ->
                    _status.value = newStatus
                }
                result.complete(HexReceiveResult.Sent)
            } catch (e: CancellationException) {
                _status.value = Status.Cancelled
                result.complete(HexReceiveResult.Cancelled)
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e.toString()
                _status.value = Status.Error(msg)
                result.complete(HexReceiveResult.Rejected(msg))
            } finally {
                sendingActive = false
                updateKeepAlive()
            }
        }
        return result
    }

    private fun updateKeepAlive() {
        val keep = socketDesired || sendingActive
        _shouldKeepAlive.value = keep
        if (keep) {
            serviceController.start()
        } else {
            serviceController.stop()
        }
    }
}
