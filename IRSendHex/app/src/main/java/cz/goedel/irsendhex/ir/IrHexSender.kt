package cz.goedel.irsendhex.ir

import android.os.SystemClock
import cz.goedel.irsendhex.Progress
import cz.goedel.irsendhex.Settings
import cz.goedel.irsendhex.Status
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/**
 * Odesílání firmwaru přes IR vysílač definovaným bootloader protokolem.
 */
class IrHexSender(
    private val transmitter: IrTransmitter,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
) {
    val hasEmitter: Boolean get() = transmitter.hasEmitter

    suspend fun send(
        firmware: Firmware,
        config: Settings,
        onStatus: (Status) -> Unit,
    ) {
        check(hasEmitter) { "Tento telefon nemá IR vysílač." }
        val startSymbol = requireNotNull(config.startSymbolValue) { "Neplatný START symbol" }

        val messages = BootProtocol.round(firmware, startSymbol, config.bitUs)
        val launcher = BootProtocol.launch(startSymbol, config.bitUs)

        onStatus(Status.Launching)
        repeat(BootProtocol.LAUNCH_REPEATS) {
            transmit(config, launcher)
        }
        delay(BootProtocol.LAUNCH_WAIT_MS.milliseconds)

        onStatus(Status.Sending(Progress(1, config.rounds, 0, messages.size)))
        for (round in 1..config.rounds) {
            for ((i, message) in messages.withIndex()) {
                transmit(config, message)
                onStatus(Status.Sending(Progress(round, config.rounds, i + 1, messages.size)))
            }
        }
        onStatus(Status.Done)
    }

    /** Odvysílá jednu zprávu a počká mezeru za ní. */
    private suspend fun transmit(config: Settings, message: Message) {
        withContext(ioDispatcher) {
            ensureActive()
            val start = elapsedRealtimeMs()
            transmitter.transmit(config.carrierHz, message.pattern)
            // Některá zařízení se z transmit() vrátí dřív, než dovysílají,
            // proto se čeká podle délky zprávy; pak mezera na zápis stránky.
            val airMs = (message.durationUs + 999) / 1000
            delay((start + airMs - elapsedRealtimeMs()).coerceAtLeast(0).milliseconds)
            delay(config.gapMs.milliseconds)
        }
    }
}
