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
import cz.goedel.irsendhex.service.IrSessionController
import cz.goedel.irsendhex.socket.HexSocketServer
import cz.goedel.irsendhex.socket.SocketServerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class Settings(
    val carrierHz: Int = 38_000,
    val rounds: Int = 3,
    val gapMs: Int = 20,
    val bitUs: Int = BootProtocol.BIT_US,
    val startSymbol: String = "%04X".format(BootProtocol.DEFAULT_START_SYMBOL),
    val socketPort: Int = HexSocketServer.DEFAULT_PORT,
) {
    /** START symbol value, or null if it is not 4 hex digits. */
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
    private val sessionController: IrSessionController,
    programRepository: ProgramRepository,
) : ViewModel() {
    private val programsError = MutableStateFlow<String?>(null)

    val hasEmitter: Boolean = sessionController.hasEmitter
    val socketState: StateFlow<SocketServerState> = sessionController.socketState
    val settings: StateFlow<Settings> = sessionController.settings
    val file: StateFlow<LoadedFile?> = sessionController.file
    val status: StateFlow<Status> = sessionController.status

    val databaseError: StateFlow<String?> = combine(
        sessionController.databaseError,
        programsError,
    ) { sessionErr, listErr -> sessionErr ?: listErr }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var socketPortText by mutableStateOf(settings.value.socketPort.toString())
        private set

    val programs: StateFlow<List<StoredProgram>> = programRepository.programs
        .catch { programsError.value = it.message ?: it.toString() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val validSocketPort: Int? get() = socketPortText.toIntOrNull()?.takeIf { it in 1..65535 }

    init {
        sessionController.startSocketServerIfIdle(validSocketPort ?: settings.value.socketPort)
    }

    fun update(new: Settings) {
        sessionController.updateSettings(new)
    }

    fun updateSocketPort(raw: String) {
        val filtered = raw.filter { it.isDigit() }.take(5)
        socketPortText = filtered
        val parsed = filtered.toIntOrNull()?.takeIf { it in 1..65535 } ?: return
        val current = settings.value
        if (parsed != current.socketPort) {
            update(current.copy(socketPort = parsed))
        }
    }

    fun startSocketServer() {
        val port = validSocketPort ?: settings.value.socketPort
        sessionController.startSocketServer(port)
    }

    fun stopSocketServer() {
        sessionController.stopSocketServer()
    }

    fun open(uri: Uri) {
        sessionController.open(uri)
    }

    /** Prepares a program from the database for sending, the same way as an opened file. */
    fun select(id: Long) {
        sessionController.select(id)
    }

    fun send() {
        sessionController.send()
    }

    fun cancel() {
        sessionController.cancelSend()
    }

    fun onNotificationPermissionGranted() {
        sessionController.requestNotificationRefresh()
    }
}
