package cz.goedel.irsendhex

import android.app.Application
import android.content.Context
import android.hardware.ConsumerIrManager
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.goedel.irsendhex.ir.BootProtocol
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.IntelHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Settings(
    val carrierHz: Int = 38_000,
    val rounds: Int = 3,
    val gapMs: Int = 20,
    val bitUs: Int = BootProtocol.BIT_US,
    val startSymbol: String = "%04X".format(BootProtocol.DEFAULT_START_SYMBOL),
) {
    /** Hodnota START symbolu, nebo null, pokud to nejsou 4 hex číslice. */
    val startSymbolValue: Int?
        get() = startSymbol.takeIf { it.length == 4 }?.toIntOrNull(16)?.takeIf { it >= 0 }
}

class LoadedFile(val name: String, val firmware: Firmware)

data class Progress(val round: Int, val rounds: Int, val message: Int, val messages: Int) {
    val fraction: Float
        get() = ((round - 1) * messages + message).toFloat() / (rounds * messages)
}

sealed interface Status {
    data object Idle : Status
    data class Sending(val progress: Progress) : Status
    data object Done : Status
    data object Cancelled : Status
    data class Error(val message: String) : Status
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ir = app.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var job: Job? = null
    private var loadJob: Job? = null

    val hasEmitter: Boolean = ir?.hasIrEmitter() == true

    var settings by mutableStateOf(loadSettings())
        private set
    var file by mutableStateOf<LoadedFile?>(null)
        private set
    var status by mutableStateOf<Status>(Status.Idle)
        private set

    val sending: Boolean get() = status is Status.Sending

    fun update(new: Settings) {
        settings = new
        prefs.edit {
            putInt("carrierHz", new.carrierHz)
            putInt("rounds", new.rounds)
            putInt("gapMs", new.gapMs)
            putInt("bitUs", new.bitUs)
            if (new.startSymbolValue != null) putString("startSymbol", new.startSymbol)
        }
    }

    private fun loadSettings(): Settings {
        val d = Settings()
        return Settings(
            carrierHz = prefs.getInt("carrierHz", d.carrierHz),
            rounds = prefs.getInt("rounds", d.rounds),
            gapMs = prefs.getInt("gapMs", d.gapMs),
            bitUs = prefs.getInt("bitUs", d.bitUs),
            startSymbol = prefs.getString("startSymbol", null) ?: d.startSymbol,
        )
    }

    fun open(uri: Uri) {
        if (sending) return
        loadJob?.cancel()
        file = null
        status = Status.Idle
        loadJob = viewModelScope.launch {
            try {
                file = withContext(Dispatchers.IO) { read(uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = Status.Error(e.message ?: e.toString())
            }
        }
    }

    private fun read(uri: Uri): LoadedFile {
        val resolver = getApplication<Application>().contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty()
        val input = resolver.openInputStream(uri) ?: error("Soubor nelze otevřít")
        val text = input.bufferedReader(Charsets.US_ASCII).use { reader ->
            val buffer = CharArray(MAX_FILE_CHARS + 1)
            var length = 0
            while (length < buffer.size) {
                val n = reader.read(buffer, length, buffer.size - length)
                if (n < 0) break
                length += n
            }
            require(length <= MAX_FILE_CHARS) { "Soubor je příliš velký" }
            String(buffer, 0, length)
        }
        return LoadedFile(name, IntelHex.parse(text))
    }

    fun send() {
        val manager = ir ?: return
        val firmware = file?.firmware ?: return
        val config = settings
        val startSymbol = config.startSymbolValue ?: return
        if (!hasEmitter || job?.isActive == true) return

        val messages = BootProtocol.round(firmware, startSymbol, config.bitUs)
        status = Status.Sending(Progress(1, config.rounds, 0, messages.size))
        job = viewModelScope.launch {
            try {
                for (round in 1..config.rounds) {
                    for ((i, message) in messages.withIndex()) {
                        withContext(Dispatchers.IO) {
                            ensureActive()
                            val start = SystemClock.elapsedRealtime()
                            manager.transmit(config.carrierHz, message.pattern)
                            // Některá zařízení se z transmit() vrátí dřív, než dovysílají,
                            // proto se čeká podle délky zprávy; pak mezera na zápis stránky.
                            val airMs = (message.durationUs + 999) / 1000
                            delay((start + airMs - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                            delay(config.gapMs.toLong())
                        }
                        status = Status.Sending(Progress(round, config.rounds, i + 1, messages.size))
                    }
                }
                status = Status.Done
            } catch (e: CancellationException) {
                status = Status.Cancelled
                throw e
            } catch (e: Exception) {
                status = Status.Error(e.message ?: e.toString())
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    private companion object {
        const val MAX_FILE_CHARS = 256 * 1024
    }
}
