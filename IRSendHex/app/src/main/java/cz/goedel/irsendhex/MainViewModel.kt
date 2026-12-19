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
import cz.goedel.irsendhex.nrf24.FrameProtocol
import cz.goedel.irsendhex.nrf24.TransferState
import cz.goedel.irsendhex.service.IrSessionController
import cz.goedel.irsendhex.socket.HexSocketServer
import cz.goedel.irsendhex.socket.SocketServerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** How the program reaches the chip. */
enum class Transport { IR, NRF24 }

data class Settings(
    val transport: Transport = Transport.IR,
    /** Device ID of the NRF24 chip to switch into its bootloader; empty = the user resets it by hand. */
    val rf24DeviceId: String = "",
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

    /** Whether [rf24DeviceId] is empty or a valid ID. */
    val rf24DeviceIdValid: Boolean
        get() = rf24DeviceId.isBlank() || FrameProtocol.parseDeviceId(rf24DeviceId) != null
}

class LoadedFile(val name: String, val firmware: Firmware) {
    val appInfo: AppInfo? = AppInfo.find(firmware)
}

/** For NRF24 there is a single round, a message is one 16 B block. */
data class Progress(
    val round: Int,
    val rounds: Int,
    val message: Int,
    val messages: Int,
    val transport: Transport = Transport.IR,
) {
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
    private val deviceRepository: DeviceRepository,
    val photoStorage: DevicePhotoStorage,
) : ViewModel() {
    private val programsError = MutableStateFlow<String?>(null)
    private val devicesError = MutableStateFlow<String?>(null)

    val hasEmitter: Boolean = sessionController.hasEmitter
    val socketState: StateFlow<SocketServerState> = sessionController.socketState
    val settings: StateFlow<Settings> = sessionController.settings
    val file: StateFlow<LoadedFile?> = sessionController.file
    val status: StateFlow<Status> = sessionController.status
    val selectedDeviceId: StateFlow<Long?> = sessionController.selectedDeviceId

    /** State of the NRF24 upload; its log also holds the IR transfers and the messages of the chips. */
    val rf24State: StateFlow<TransferState> = sessionController.rf24State
    val deviceLogEnabled: StateFlow<Boolean> = sessionController.deviceLogEnabled

    val databaseError: StateFlow<String?> = combine(
        sessionController.databaseError,
        programsError,
        devicesError,
    ) { sessionErr, listErr, devErr -> sessionErr ?: listErr ?: devErr }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var socketPortText by mutableStateOf(settings.value.socketPort.toString())
        private set

    val programs: StateFlow<List<StoredProgram>> = programRepository.programs
        .catch { programsError.value = it.message ?: it.toString() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val devices: StateFlow<List<Device>> = deviceRepository.devices
        .catch { devicesError.value = it.message ?: it.toString() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedDevice: StateFlow<Device?> = combine(
        devices,
        selectedDeviceId,
    ) { deviceList, activeId ->
        if (activeId == null) null else deviceList.firstOrNull { it.id == activeId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

    fun setDeviceLog(enabled: Boolean) {
        sessionController.setDeviceLog(enabled)
    }

    fun clearLog() {
        sessionController.clearLog()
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

    fun selectDevice(device: Device, loadLastProgram: Boolean = false) {
        sessionController.selectDevice(device, loadLastProgram)
    }

    fun clearSelectedDevice() {
        sessionController.clearSelectedDevice()
    }

    fun saveDevice(
        existingId: Long?,
        name: String,
        photoPath: String?,
        previousPhotoPath: String?,
        config: Settings,
        activate: Boolean = false,
        onSaved: (Device) -> Unit = {},
    ) {
        devicesError.value = null
        viewModelScope.launch {
            try {
                val id = if (existingId == null) {
                    deviceRepository.create(name = name, photoPath = photoPath, config = config)
                } else {
                    deviceRepository.update(id = existingId, name = name, photoPath = photoPath, config = config)
                    existingId
                }
                if (previousPhotoPath != null && previousPhotoPath != photoPath) {
                    photoStorage.deletePhoto(previousPhotoPath)
                }
                val saved = deviceRepository.getById(id) ?: return@launch
                if (activate) {
                    sessionController.selectDevice(saved)
                } else {
                    sessionController.onDeviceUpdated(saved)
                }
                onSaved(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                devicesError.value = e.message ?: e.toString()
            }
        }
    }

    fun deleteDevice(device: Device, onDeleted: () -> Unit = {}) {
        devicesError.value = null
        viewModelScope.launch {
            try {
                deviceRepository.delete(device.id)
                photoStorage.deletePhoto(device.photoPath)
                sessionController.onDeviceDeleted(device.id)
                onDeleted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                devicesError.value = e.message ?: e.toString()
            }
        }
    }
}
