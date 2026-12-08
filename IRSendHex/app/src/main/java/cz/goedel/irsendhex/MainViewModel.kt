package cz.goedel.irsendhex

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.goedel.irsendhex.ir.AppInfo
import cz.goedel.irsendhex.ir.BootProtocol
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.IrHexSender
import cz.goedel.irsendhex.socket.HexReceiveResult
import cz.goedel.irsendhex.socket.HexSocketServer
import cz.goedel.irsendhex.socket.SocketServerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Settings(
    val carrierHz: Int = 38_000,
    val rounds: Int = 3,
    val gapMs: Int = 20,
    val bitUs: Int = BootProtocol.BIT_US,
    val startSymbol: String = "%04X".format(BootProtocol.DEFAULT_START_SYMBOL),
    val socketPort: Int = HexSocketServer.DEFAULT_PORT,
) {
    /** Hodnota START symbolu, nebo null, pokud to nejsou 4 hex číslice. */
    val startSymbolValue: Int?
        get() = startSymbol.takeIf { it.length == 4 }?.toIntOrNull(16)?.takeIf { it >= 0 }
}

class LoadedFile(val name: String, val firmware: Firmware) {
    val appInfo: AppInfo? = AppInfo.find(firmware)
}

data class Progress(val round: Int, val rounds: Int, val message: Int, val messages: Int) {
    val fraction: Float
        get() = ((round - 1) * messages + message).toFloat() / (rounds * messages)
}

sealed interface Status {
    data object Idle : Status
    data object Launching : Status
    data class Sending(val progress: Progress) : Status
    data object Done : Status
    data object Cancelled : Status
    data class Error(val message: String) : Status
}

class MainViewModel(
    private val settingsRepository: SettingsRepository,
    private val fileReader: HexFileReader,
    private val irHexSender: IrHexSender,
    private val socketServer: HexSocketServer,
    private val programRepository: ProgramRepository,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private var job: Job? = null
    private var loadJob: Job? = null

    val hasEmitter: Boolean = irHexSender.hasEmitter
    val socketState: StateFlow<SocketServerState> = socketServer.state

    var settings by mutableStateOf(settingsRepository.load())
        private set
    var socketPortText by mutableStateOf(settings.socketPort.toString())
        private set
    var file by mutableStateOf<LoadedFile?>(null)
        private set
    var status by mutableStateOf<Status>(Status.Idle)
        private set
    var databaseError by mutableStateOf<String?>(null)
        private set

    val programs: StateFlow<List<StoredProgram>> = programRepository.programs
        .catch { databaseError = it.message ?: it.toString() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val sending: Boolean get() = status is Status.Launching || status is Status.Sending
    val validSocketPort: Int? get() = socketPortText.toIntOrNull()?.takeIf { it in 1..65535 }

    init {
        startSocketServer()
    }

    fun update(new: Settings) {
        settings = new
        settingsRepository.save(new)
    }

    fun updateSocketPort(raw: String) {
        val filtered = raw.filter { it.isDigit() }.take(5)
        socketPortText = filtered
        val parsed = filtered.toIntOrNull()?.takeIf { it in 1..65535 } ?: return
        if (parsed != settings.socketPort) {
            update(settings.copy(socketPort = parsed))
        }
    }

    fun startSocketServer() {
        val port = validSocketPort ?: settings.socketPort
        viewModelScope.launch(mainDispatcher) {
            socketServer.start(
                scope = viewModelScope,
                port = port,
                onHexReceived = ::handleSocketHex,
            )
        }
    }

    fun stopSocketServer() {
        viewModelScope.launch(mainDispatcher) {
            socketServer.stop()
        }
    }

    fun open(uri: Uri) {
        if (sending) return
        loadJob?.cancel()
        file = null
        status = Status.Idle
        loadJob = viewModelScope.launch(mainDispatcher) {
            try {
                val loaded = withContext(ioDispatcher) { fileReader.read(uri) }
                file = loaded
                store(loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = Status.Error(e.message ?: e.toString())
            }
        }
    }

    /** Připraví program z databáze k odeslání, stejně jako otevřený soubor. */
    fun select(id: Long) {
        if (sending) return
        loadJob?.cancel()
        file = null
        status = Status.Idle
        databaseError = null
        loadJob = viewModelScope.launch(mainDispatcher) {
            try {
                file = programRepository.load(id) ?: error("Program už v databázi není")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = Status.Error(e.message ?: e.toString())
            }
        }
    }

    /** Ukládá se nezávisle na odesílání; chyba databáze mu nesmí bránit. */
    private fun store(loaded: LoadedFile) {
        databaseError = null
        viewModelScope.launch(mainDispatcher) {
            try {
                programRepository.save(loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                databaseError = e.message ?: e.toString()
            }
        }
    }

    fun send() {
        val firmware = file?.firmware ?: return
        val config = settings
        if (!hasEmitter || config.startSymbolValue == null || job?.isActive == true) return
        launchSend(firmware, config)
    }

    private suspend fun handleSocketHex(sourceName: String, firmware: Firmware): HexReceiveResult {
        val deferred = withContext(mainDispatcher) {
            if (job?.isActive == true) {
                return@withContext CompletableDeferred<HexReceiveResult>(
                    HexReceiveResult.Rejected("Přenos již probíhá")
                )
            }
            loadJob?.cancel()
            val loaded = LoadedFile(sourceName, firmware)
            file = loaded
            store(loaded)
            val config = settings
            if (!hasEmitter) {
                val msg = "Tento telefon nemá IR vysílač."
                status = Status.Error(msg)
                return@withContext CompletableDeferred<HexReceiveResult>(
                    HexReceiveResult.Rejected(msg)
                )
            }
            if (config.startSymbolValue == null) {
                val msg = "Neplatný START symbol"
                status = Status.Error(msg)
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
        status = Status.Launching
        job = viewModelScope.launch(mainDispatcher) {
            try {
                irHexSender.send(firmware, config) { newStatus ->
                    status = newStatus
                }
                result.complete(HexReceiveResult.Sent)
            } catch (e: CancellationException) {
                status = Status.Cancelled
                result.complete(HexReceiveResult.Cancelled)
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: e.toString()
                status = Status.Error(msg)
                result.complete(HexReceiveResult.Rejected(msg))
            }
        }
        return result
    }

    fun cancel() {
        job?.cancel()
    }

    override fun onCleared() {
        socketServer.close()
    }
}
