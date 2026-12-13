package cz.goedel.irsendhex.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.goedel.irsendhex.Device
import cz.goedel.irsendhex.DevicePhotoStorage
import cz.goedel.irsendhex.LoadedFile
import cz.goedel.irsendhex.MainViewModel
import cz.goedel.irsendhex.Progress
import cz.goedel.irsendhex.R
import cz.goedel.irsendhex.Settings
import cz.goedel.irsendhex.Status
import cz.goedel.irsendhex.StoredProgram
import cz.goedel.irsendhex.ir.BootProtocol
import cz.goedel.irsendhex.socket.SocketServerState
import cz.goedel.irsendhex.ui.theme.IRSendHexTheme
import kotlin.math.roundToInt

@Composable
fun ProgrammingScreen(
    vm: MainViewModel,
    onOpenDevices: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.open(uri)
    }
    val socketState by vm.socketState.collectAsState()
    val settings by vm.settings.collectAsState()
    val file by vm.file.collectAsState()
    val status by vm.status.collectAsState()
    val databaseError by vm.databaseError.collectAsState()
    val programs by vm.programs.collectAsState()
    val selectedDevice by vm.selectedDevice.collectAsState()
    val sending = status is Status.Launching || status is Status.Sending
    var showPrograms by rememberSaveable { mutableStateOf(false) }
    if (showPrograms) {
        ProgramDialog(
            programs = programs,
            onSelect = {
                showPrograms = false
                vm.select(it)
            },
            onDismiss = { showPrograms = false },
        )
    }
    val view = LocalView.current
    DisposableEffect(sending) {
        view.keepScreenOn = sending
        onDispose { view.keepScreenOn = false }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        AnimatedVisibility(visible = status !is Status.Idle) {
            FlashingProgressCard(
                status = status,
                fileName = file?.let { loaded ->
                    loaded.appInfo?.let { "${it.name} ${it.version}" } ?: loaded.name
                },
                onCancel = vm::cancel,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            if (!vm.hasEmitter) {
                Text(stringResource(R.string.no_emitter), color = MaterialTheme.colorScheme.error)
            }

            ActiveDeviceCard(
                device = selectedDevice,
                photoStorage = vm.photoStorage,
                enabled = !sending,
                onSelectDevice = onOpenDevices,
                onClearDevice = vm::clearSelectedDevice,
            )

            SocketServerCard(
                state = socketState,
                portText = vm.socketPortText,
                portValid = vm.validSocketPort != null,
                sending = sending,
                onPortChange = vm::updateSocketPort,
                onToggle = { enabled ->
                    if (enabled) vm.startSocketServer() else vm.stopSocketServer()
                },
            )

            OutlinedButton(
                // HEX files have no established MIME type, so nothing is filtered
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !sending,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.open_file)) }

            OutlinedButton(
                onClick = { showPrograms = true },
                enabled = !sending,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.programs_button, programs.size)) }

            databaseError?.let {
                Text(stringResource(R.string.database_error, it), color = MaterialTheme.colorScheme.error)
            }

            file?.let { FileInfo(it, settings) }

            SettingsForm(settings, enabled = !sending, onChange = vm::update)

            if (sending) {
                OutlinedButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.cancel))
                }
            } else {
                Button(
                    onClick = vm::send,
                    enabled = vm.hasEmitter && file != null && settings.startSymbolValue != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.send)) }
            }
        }
    }
}

@Composable
private fun ActiveDeviceCard(
    device: Device?,
    photoStorage: DevicePhotoStorage?,
    enabled: Boolean,
    onSelectDevice: () -> Unit,
    onClearDevice: () -> Unit,
) {
    val containerColor = if (device != null) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (device != null) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        if (device != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DevicePhoto(
                    photoPath = device.photoPath,
                    photoStorage = photoStorage,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.active_device_label),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val lastProgram = device.lastProgramName
                    if (!lastProgram.isNullOrBlank()) {
                        Text(
                            text = stringResource(R.string.active_device_last_program, lastProgram),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = onSelectDevice, enabled = enabled) {
                        Text(stringResource(R.string.active_device_change))
                    }
                    TextButton(onClick = onClearDevice, enabled = enabled) {
                        Text(stringResource(R.string.active_device_clear))
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.active_device_none),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.active_device_none_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = onSelectDevice, enabled = enabled) {
                    Text(stringResource(R.string.active_device_choose))
                }
            }
        }
    }
}

@Composable
private fun SocketServerCard(
    state: SocketServerState,
    portText: String,
    portValid: Boolean,
    sending: Boolean,
    onPortChange: (String) -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val isListening = state is SocketServerState.Listening
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.socket_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Switch(
                    checked = isListening,
                    onCheckedChange = onToggle,
                    enabled = !sending && (isListening || portValid),
                )
            }

            OutlinedTextField(
                value = portText,
                onValueChange = onPortChange,
                label = { Text(stringResource(R.string.socket_port)) },
                isError = !portValid,
                singleLine = true,
                enabled = !isListening && !sending,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            when (state) {
                SocketServerState.Stopped -> {
                    Text(
                        stringResource(R.string.socket_stopped),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is SocketServerState.Listening -> {
                    val primaryHost = state.addresses.firstOrNull() ?: "0.0.0.0"
                    val endpoints = if (state.addresses.isEmpty()) {
                        "0.0.0.0:${state.port}"
                    } else {
                        state.addresses.joinToString(", ") { "$it:${state.port}" }
                    }
                    Text(
                        stringResource(R.string.socket_listening, endpoints),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(R.string.socket_usage_hint, primaryHost, state.port),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is SocketServerState.Error -> {
                    Text(
                        stringResource(R.string.socket_error, state.message),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun FileInfo(file: LoadedFile, settings: Settings) {
    val pages = file.firmware.pages.size
    val messageMs = BootProtocol.MESSAGE_BITS * settings.bitUs / 1000.0 + settings.gapMs
    val launchMs = BootProtocol.LAUNCH_REPEATS *
        (BootProtocol.LAUNCH_BITS * settings.bitUs / 1000.0 + settings.gapMs) +
        BootProtocol.LAUNCH_WAIT_MS
    val seconds = ((launchMs + settings.rounds * pages * messageMs) / 1000.0).roundToInt()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(file.name, style = MaterialTheme.typography.titleMedium)
            val info = file.appInfo
            Text(
                if (info != null) {
                    stringResource(R.string.app_info, info.name, info.version)
                } else {
                    stringResource(R.string.no_app_info)
                }
            )
            Text(stringResource(R.string.file_info, file.firmware.byteCount, pages))
            Text(stringResource(R.string.duration, seconds))
            if (file.firmware.pages.first().address != 0) {
                Text(stringResource(R.string.no_page_zero), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ProgramDialog(
    programs: List<StoredProgram>,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.programs_title)) },
        text = {
            if (programs.isEmpty()) {
                Text(stringResource(R.string.programs_empty))
            } else {
                LazyColumn {
                    items(programs, key = { it.id }) { program ->
                        ListItem(
                            headlineContent = { Text("${program.name} ${program.version}") },
                            supportingContent = { Text(stringResource(R.string.program_size, program.size)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { onSelect(program.id) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
internal fun SettingsForm(
    settings: Settings,
    enabled: Boolean,
    onChange: (Settings) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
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

        // lower limit 10 ms: that is how long a page write takes in the ATtiny
        Text(stringResource(R.string.gap, settings.gapMs))
        Slider(
            value = settings.gapMs.toFloat(),
            onValueChange = { onChange(settings.copy(gapMs = it.roundToInt())) },
            valueRange = 10f..100f,
            enabled = enabled,
        )

        // Compensates for the ATtiny RC oscillator deviation, 5 µs step
        Text(stringResource(R.string.bit_length, settings.bitUs))
        Slider(
            value = settings.bitUs.toFloat(),
            onValueChange = { onChange(settings.copy(bitUs = (it / 5).roundToInt() * 5)) },
            valueRange = 450f..550f,
            enabled = enabled,
        )

        Spacer(modifier = Modifier.height(8.dp))
        StartSymbolSelector(
            value = settings.startSymbol,
            isValid = settings.startSymbolValue != null,
            predefinedSymbols = BootProtocol.PREDEFINED_START_SYMBOLS,
            enabled = enabled,
            onValueChange = { onChange(settings.copy(startSymbol = it)) },
        )
    }
}

@Composable
private fun StartSymbolSelector(
    value: String,
    isValid: Boolean,
    predefinedSymbols: List<String>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { input ->
                val hexOnly = input.uppercase()
                    .filter { it in '0'..'9' || it in 'A'..'F' }
                    .take(4)
                onValueChange(hexOnly)
            },
            label = { Text(stringResource(R.string.start_symbol)) },
            prefix = { Text("0x") },
            isError = !isValid,
            supportingText = if (!isValid) {
                { Text(stringResource(R.string.start_symbol_error)) }
            } else {
                null
            },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = stringResource(R.string.start_symbol_presets),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (symbol in predefinedSymbols) {
                FilterChip(
                    selected = value.equals(symbol, ignoreCase = true),
                    onClick = { onValueChange(symbol) },
                    enabled = enabled,
                    label = { Text(symbol) },
                )
            }
        }
    }
}

@Composable
private fun FlashingProgressCard(
    status: Status,
    fileName: String?,
    modifier: Modifier = Modifier,
    onCancel: () -> Unit = {},
) {
    if (status is Status.Idle) return

    val containerColor = when (status) {
        Status.Launching, is Status.Sending -> MaterialTheme.colorScheme.primaryContainer
        Status.Done -> MaterialTheme.colorScheme.secondaryContainer
        Status.Cancelled -> MaterialTheme.colorScheme.surfaceVariant
        is Status.Error -> MaterialTheme.colorScheme.errorContainer
        Status.Idle -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when (status) {
        Status.Launching, is Status.Sending -> MaterialTheme.colorScheme.onPrimaryContainer
        Status.Done -> MaterialTheme.colorScheme.onSecondaryContainer
        Status.Cancelled -> MaterialTheme.colorScheme.onSurfaceVariant
        is Status.Error -> MaterialTheme.colorScheme.onErrorContainer
        Status.Idle -> MaterialTheme.colorScheme.onSurface
    }
    val titleRes = when (status) {
        Status.Launching -> R.string.flashing_title_launching
        is Status.Sending -> R.string.flashing_title_sending
        Status.Done -> R.string.flashing_title_done
        Status.Cancelled -> R.string.flashing_title_cancelled
        is Status.Error -> R.string.flashing_title_error
        Status.Idle -> R.string.app_name
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(titleRes),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!fileName.isNullOrBlank()) {
                        Text(
                            text = fileName,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                when (status) {
                    Status.Launching -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 3.dp,
                            color = contentColor,
                        )
                    }

                    is Status.Sending -> {
                        val percent = (status.progress.fraction * 100f).roundToInt().coerceIn(0, 100)
                        Text(
                            text = stringResource(R.string.flashing_percent, percent),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Status.Done -> {
                        Text(
                            text = stringResource(R.string.flashing_percent, 100),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    else -> Unit
                }
            }

            when (status) {
                Status.Launching -> {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        strokeCap = StrokeCap.Round,
                    )
                    Text(
                        text = stringResource(R.string.launching),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is Status.Sending -> {
                    val p = status.progress
                    val animatedProgress by animateFloatAsState(
                        targetValue = p.fraction.coerceIn(0f, 1f),
                        label = "flashingProgress",
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        strokeCap = StrokeCap.Round,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.flashing_round, p.round, p.rounds),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.flashing_page, p.message, p.messages),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                Status.Done -> {
                    LinearProgressIndicator(
                        progress = { 1f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        strokeCap = StrokeCap.Round,
                    )
                    Text(
                        text = stringResource(R.string.done),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                Status.Cancelled -> {
                    Text(
                        text = stringResource(R.string.cancelled),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is Status.Error -> {
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                Status.Idle -> Unit
            }

            if (status is Status.Launching || status is Status.Sending) {
                OutlinedButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
                    border = BorderStroke(1.dp, contentColor.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun StartSymbolSelectorPreview() {
    IRSendHexTheme {
        StartSymbolSelector(
            value = BootProtocol.PREDEFINED_START_SYMBOLS.first(),
            isValid = true,
            predefinedSymbols = BootProtocol.PREDEFINED_START_SYMBOLS,
            enabled = true,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun FlashingProgressCardSendingPreview() {
    IRSendHexTheme {
        FlashingProgressCard(
            status = Status.Sending(Progress(round = 2, rounds = 3, message = 5, messages = 12)),
            fileName = "firmware.hex",
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ActiveDeviceCardPreview() {
    IRSendHexTheme {
        ActiveDeviceCard(
            device = Device(
                id = 1,
                name = "ATtiny85 Sensor",
                photoPath = null,
                carrierHz = 38_000,
                rounds = 3,
                gapMs = 20,
                bitUs = 500,
                startSymbol = "4655",
                lastProgramId = 1,
                lastProgramName = "blink 1.0",
                lastProgramUploadedAt = 1_700_000_000_000L,
            ),
            photoStorage = null,
            enabled = true,
            onSelectDevice = {},
            onClearDevice = {},
        )
    }
}
