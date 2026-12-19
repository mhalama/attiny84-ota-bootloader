package cz.goedel.irsendhex.nrf24

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TransferState(
    val running: Boolean = false,
    val status: String = "Idle",
    val block: Int = 0,
    val blockCount: Int = 0,
    val bytesPerSecond: Int = 0,
    val retries: Int = 0,
    val log: List<String> = emptyList(),
)

/** Upload progress and the log, written by the uploader and observed by the UI. */
class TransferRepository {
    private val mutable = MutableStateFlow(TransferState())
    val state: StateFlow<TransferState> = mutable.asStateFlow()

    fun update(change: (TransferState) -> TransferState) = mutable.update(change)

    fun log(message: String) {
        val line = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date()) + "  " + message
        update { it.copy(log = (it.log + line).takeLast(200)) }
    }
}
