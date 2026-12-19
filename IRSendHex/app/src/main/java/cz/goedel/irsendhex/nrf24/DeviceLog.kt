package cz.goedel.irsendhex.nrf24

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Scans for what the device advertises. Used from the main thread only. */
interface LogScanner {
    /** [onData] gets the manufacturer data; returns false when the radio is unavailable. */
    fun start(onData: (ByteArray) -> Unit, onError: (String) -> Unit): Boolean
    fun stop()
}

/**
 * Writes the messages of running applications into the log while switched on.
 * Main thread only. [SenderService] must be in the foreground meanwhile.
 */
class DeviceLog(
    private val repository: TransferRepository,
    private val scanner: LogScanner,
    private val scope: CoroutineScope,
    private val clock: Clock,
) {
    private val mutable = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = mutable.asStateFlow()

    private var job: Job? = null
    /** When each message was last heard, to show its repeated copies once. */
    private val heard = mutableMapOf<Pair<Int, String>, Long>()

    fun enable() {
        if (mutable.value || !startScan()) return
        mutable.value = true
        repository.log("Listening for device messages")
        job = scope.launch {
            while (true) {
                // Android demotes a scan that has run for 30 minutes
                delay(RESTART_MS)
                scanner.stop()
                if (!startScan()) disable()
            }
        }
    }

    fun disable() {
        if (!mutable.value) return
        mutable.value = false
        job?.cancel()
        scanner.stop()
        heard.clear()
        repository.log("Stopped listening for device messages")
    }

    private fun startScan() = scanner.start(::receive) {
        repository.log(it)
        disable()
    }

    private fun receive(data: ByteArray) {
        if (!mutable.value) return
        val message = FrameProtocol.parseLog(data) ?: return
        val now = clock.now()
        heard.values.removeAll { now - it > REPEAT_MS }
        if (heard.put(message.deviceId to message.text, now) == null) {
            repository.log("Device %04X: %s".format(message.deviceId, message.text))
        }
    }

    companion object {
        const val REPEAT_MS = 2_000L
        private const val RESTART_MS = 10 * 60_000L
    }
}
