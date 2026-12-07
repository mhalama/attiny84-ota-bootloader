package cz.goedel.irsendhex

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cz.goedel.irsendhex.ir.BootProtocol
import cz.goedel.irsendhex.ui.theme.IRSendHexTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IRSendHexTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MainScreen(viewModel, Modifier.padding(innerPadding))
                }
            }
        }
    }
}

@Composable
private fun MainScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.open(uri)
    }
    val view = LocalView.current
    DisposableEffect(vm.sending) {
        view.keepScreenOn = vm.sending
        onDispose { view.keepScreenOn = false }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        if (!vm.hasEmitter) {
            Text(stringResource(R.string.no_emitter), color = MaterialTheme.colorScheme.error)
        }

        OutlinedButton(
            // HEX soubory nemají ustálený MIME typ, proto se nefiltruje
            onClick = { picker.launch(arrayOf("*/*")) },
            enabled = !vm.sending,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.open_file)) }

        vm.file?.let { FileInfo(it, vm.settings) }

        SettingsForm(vm.settings, enabled = !vm.sending, onChange = vm::update)

        if (vm.sending) {
            OutlinedButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cancel))
            }
        } else {
            Button(
                onClick = vm::send,
                enabled = vm.hasEmitter && vm.file != null && vm.settings.startSymbolValue != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.send)) }
        }

        StatusView(vm.status)
    }
}

@Composable
private fun FileInfo(file: LoadedFile, settings: Settings) {
    val pages = file.firmware.pages.size
    val messageMs = BootProtocol.MESSAGE_BITS * settings.bitUs / 1000.0 + settings.gapMs
    val seconds = (settings.rounds * pages * messageMs / 1000.0).roundToInt()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(file.name, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.file_info, file.firmware.byteCount, pages))
            Text(stringResource(R.string.duration, seconds))
            if (file.firmware.pages.first().address != 0) {
                Text(stringResource(R.string.no_page_zero), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun SettingsForm(settings: Settings, enabled: Boolean, onChange: (Settings) -> Unit) {
    Column {
        Text(stringResource(R.string.carrier))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (hz in listOf(36_000, 38_000, 40_000, 56_000)) {
                FilterChip(
                    selected = settings.carrierHz == hz,
                    onClick = { onChange(settings.copy(carrierHz = hz)) },
                    enabled = enabled,
                    label = { Text("${hz / 1000} kHz") },
                )
            }
        }

        Text(stringResource(R.string.rounds, settings.rounds))
        Slider(
            value = settings.rounds.toFloat(),
            onValueChange = { onChange(settings.copy(rounds = it.roundToInt())) },
            valueRange = 1f..5f,
            steps = 3,
            enabled = enabled,
        )

        // dolní mez 10 ms: tak dlouho trvá zápis stránky v ATtiny
        Text(stringResource(R.string.gap, settings.gapMs))
        Slider(
            value = settings.gapMs.toFloat(),
            onValueChange = { onChange(settings.copy(gapMs = it.roundToInt())) },
            valueRange = 10f..100f,
            enabled = enabled,
        )

        // Kompenzace odchylky RC oscilátoru ATtiny, krok 5 µs
        Text(stringResource(R.string.bit_length, settings.bitUs))
        Slider(
            value = settings.bitUs.toFloat(),
            onValueChange = { onChange(settings.copy(bitUs = (it / 5).roundToInt() * 5)) },
            valueRange = 450f..550f,
            enabled = enabled,
        )

        OutlinedTextField(
            value = settings.startSymbol,
            onValueChange = { onChange(settings.copy(startSymbol = it.trim().uppercase().take(4))) },
            label = { Text(stringResource(R.string.start_symbol)) },
            isError = settings.startSymbolValue == null,
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun StatusView(status: Status) {
    when (status) {
        Status.Idle -> Unit
        is Status.Sending -> {
            val p = status.progress
            LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.progress, p.round, p.rounds, p.message, p.messages))
        }

        Status.Done -> Text(stringResource(R.string.done))
        Status.Cancelled -> Text(stringResource(R.string.cancelled))
        is Status.Error -> Text(status.message, color = MaterialTheme.colorScheme.error)
    }
}
