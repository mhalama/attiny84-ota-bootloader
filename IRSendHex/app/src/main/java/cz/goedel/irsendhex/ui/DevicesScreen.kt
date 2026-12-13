package cz.goedel.irsendhex.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import cz.goedel.irsendhex.Device
import cz.goedel.irsendhex.DevicePhotoStorage
import cz.goedel.irsendhex.MainViewModel
import cz.goedel.irsendhex.R
import cz.goedel.irsendhex.Settings
import cz.goedel.irsendhex.Status
import cz.goedel.irsendhex.ui.icons.AddAPhotoIcon
import cz.goedel.irsendhex.ui.icons.AddIcon
import cz.goedel.irsendhex.ui.icons.ArrowBackIcon
import cz.goedel.irsendhex.ui.icons.DeveloperBoardIcon
import cz.goedel.irsendhex.ui.theme.IRSendHexTheme
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun DevicesScreen(
    vm: MainViewModel,
    onAddDevice: () -> Unit,
    onEditDevice: (Long) -> Unit,
    onProgramDevice: (Device) -> Unit,
    modifier: Modifier = Modifier,
) {
    val devices by vm.devices.collectAsState()
    val selectedDeviceId by vm.selectedDeviceId.collectAsState()
    val status by vm.status.collectAsState()
    val databaseError by vm.databaseError.collectAsState()
    val sending = status is Status.Launching || status is Status.Sending

    DevicesListContent(
        devices = devices,
        selectedDeviceId = selectedDeviceId,
        photoStorage = vm.photoStorage,
        sending = sending,
        databaseError = databaseError,
        onAddDevice = onAddDevice,
        onEditDevice = onEditDevice,
        onProgramDevice = onProgramDevice,
        modifier = modifier,
    )
}

@Composable
private fun DevicesListContent(
    devices: List<Device>,
    selectedDeviceId: Long?,
    photoStorage: DevicePhotoStorage?,
    sending: Boolean,
    databaseError: String?,
    onAddDevice: () -> Unit,
    onEditDevice: (Long) -> Unit,
    onProgramDevice: (Device) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = stringResource(R.string.devices_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
            )

            databaseError?.let {
                Text(
                    text = stringResource(R.string.database_error, it),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (devices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.size(72.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = DeveloperBoardIcon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.devices_empty_title),
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource(R.string.devices_empty_message),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = onAddDevice) {
                            Icon(imageVector = AddIcon, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.devices_add))
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(devices, key = { it.id }) { device ->
                        DeviceListItemCard(
                            device = device,
                            isActive = device.id == selectedDeviceId,
                            photoStorage = photoStorage,
                            sending = sending,
                            onEdit = { onEditDevice(device.id) },
                            onProgram = { onProgramDevice(device) },
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onAddDevice,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            Icon(
                imageVector = AddIcon,
                contentDescription = stringResource(R.string.devices_add),
            )
        }
    }
}

@Composable
private fun DeviceListItemCard(
    device: Device,
    isActive: Boolean,
    photoStorage: DevicePhotoStorage?,
    sending: Boolean,
    onEdit: () -> Unit,
    onProgram: () -> Unit,
) {
    val border = if (isActive) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        null
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit),
        border = border,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DevicePhoto(
                    photoPath = device.photoPath,
                    photoStorage = photoStorage,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isActive) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ) {
                                Text(
                                    text = stringResource(R.string.device_badge_active),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(
                            R.string.device_config_summary,
                            device.startSymbol,
                            device.carrierHz / 1000,
                            device.bitUs,
                            device.rounds,
                            device.gapMs,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Text(
                        text = formatLastProgramText(device),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (device.lastProgramName != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                val editLabel = stringResource(R.string.device_action_edit)
                val programLabel = stringResource(R.string.device_action_program)
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier.semantics { contentDescription = "$editLabel ${device.name}" },
                ) {
                    Text(editLabel)
                }
                FilledTonalButton(
                    onClick = onProgram,
                    enabled = !sending,
                    modifier = Modifier.semantics { contentDescription = "$programLabel ${device.name}" },
                ) {
                    Text(programLabel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDetailScreen(
    deviceId: Long?,
    vm: MainViewModel,
    onBack: () -> Unit,
    onProgramDevice: (Device, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val devices by vm.devices.collectAsState()
    val globalSettings by vm.settings.collectAsState()
    val status by vm.status.collectAsState()
    val sending = status is Status.Launching || status is Status.Sending

    val existingDevice = remember(deviceId, devices) {
        if (deviceId == null) null else devices.firstOrNull { it.id == deviceId }
    }

    var initialized by rememberSaveable(deviceId) { mutableStateOf(false) }
    var name by rememberSaveable(deviceId) { mutableStateOf("") }
    var photoPath by rememberSaveable(deviceId) { mutableStateOf<String?>(null) }
    var carrierHz by rememberSaveable(deviceId) { mutableStateOf(globalSettings.carrierHz) }
    var rounds by rememberSaveable(deviceId) { mutableStateOf(globalSettings.rounds) }
    var gapMs by rememberSaveable(deviceId) { mutableStateOf(globalSettings.gapMs) }
    var bitUs by rememberSaveable(deviceId) { mutableStateOf(globalSettings.bitUs) }
    var startSymbol by rememberSaveable(deviceId) { mutableStateOf(globalSettings.startSymbol) }
    var photoError by rememberSaveable(deviceId) { mutableStateOf<String?>(null) }
    var showDeleteConfirm by rememberSaveable(deviceId) { mutableStateOf(false) }
    var pendingCameraUriText by rememberSaveable(deviceId) { mutableStateOf<String?>(null) }

    val draftPhotosCreated = remember(deviceId) { mutableStateListOf<String>() }
    var savedSuccessfully by remember(deviceId) { mutableStateOf(false) }

    LaunchedEffect(deviceId, existingDevice) {
        if (!initialized) {
            if (deviceId == null) {
                initialized = true
            } else if (existingDevice != null) {
                name = existingDevice.name
                photoPath = existingDevice.photoPath
                carrierHz = existingDevice.carrierHz
                rounds = existingDevice.rounds
                gapMs = existingDevice.gapMs
                bitUs = existingDevice.bitUs
                startSymbol = existingDevice.startSymbol
                initialized = true
            }
        }
    }

    DisposableEffect(deviceId) {
        onDispose {
            if (!savedSuccessfully) {
                for (path in draftPhotosCreated) {
                    vm.photoStorage.deletePhoto(path)
                }
            }
        }
    }

    val coroutineScope = rememberCoroutineScope()
    fun importPhoto(uri: Uri) {
        photoError = null
        coroutineScope.launch {
            try {
                val importedPath = vm.photoStorage.importFromUri(uri)
                val previous = photoPath
                if (previous != null && previous in draftPhotosCreated && previous != importedPath) {
                    vm.photoStorage.deletePhoto(previous)
                    draftPhotosCreated.remove(previous)
                }
                draftPhotosCreated.add(importedPath)
                photoPath = importedPath
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                photoError = e.message ?: e.toString()
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) importPhoto(uri)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val uriText = pendingCameraUriText
        pendingCameraUriText = null
        if (success && uriText != null) {
            importPhoto(uriText.toUri())
        }
    }

    val draftConfig = Settings(
        carrierHz = carrierHz,
        rounds = rounds,
        gapMs = gapMs,
        bitUs = bitUs,
        startSymbol = startSymbol,
        socketPort = globalSettings.socketPort,
    )
    val canSave = name.isNotBlank() && draftConfig.startSymbolValue != null

    fun saveAndFinish(activateAndOpenProgramming: Boolean) {
        if (!canSave) return
        val keptPath = photoPath
        savedSuccessfully = true
        for (path in draftPhotosCreated) {
            if (path != keptPath) {
                vm.photoStorage.deletePhoto(path)
            }
        }
        vm.saveDevice(
            existingId = existingDevice?.id,
            name = name,
            photoPath = keptPath,
            previousPhotoPath = existingDevice?.photoPath,
            config = draftConfig,
            activate = activateAndOpenProgramming,
            onSaved = { saved ->
                if (activateAndOpenProgramming) {
                    onProgramDevice(saved, false)
                } else {
                    onBack()
                }
            },
        )
    }

    if (showDeleteConfirm && existingDevice != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.device_delete_confirm_title)) },
            text = { Text(stringResource(R.string.device_delete_confirm_message, existingDevice.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        vm.deleteDevice(existingDevice) {
                            onBack()
                        }
                    },
                ) {
                    Text(
                        text = stringResource(R.string.device_delete_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.device_delete_cancel_action))
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        TopAppBar(
            windowInsets = WindowInsets(0.dp),
            title = {
                Text(
                    text = if (deviceId == null) {
                        stringResource(R.string.device_detail_new_title)
                    } else {
                        stringResource(R.string.device_detail_edit_title)
                    },
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = ArrowBackIcon,
                        contentDescription = stringResource(R.string.navigate_back),
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Photo section
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.device_photo_section),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    DevicePhoto(
                        photoPath = photoPath,
                        photoStorage = vm.photoStorage,
                        placeholderIcon = AddAPhotoIcon,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                    photoError?.let {
                        Text(
                            text = stringResource(R.string.device_photo_error, it),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                photoError = null
                                runCatching {
                                    val captureUri = vm.photoStorage.createCameraCaptureUri()
                                    pendingCameraUriText = captureUri.toString()
                                    cameraLauncher.launch(captureUri)
                                }.onFailure { e ->
                                    photoError = e.message ?: e.toString()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.device_photo_take))
                        }
                        OutlinedButton(
                            onClick = {
                                photoError = null
                                galleryLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.device_photo_gallery))
                        }
                    }
                    if (photoPath != null) {
                        TextButton(
                            onClick = {
                                val current = photoPath
                                if (current != null && current in draftPhotosCreated) {
                                    vm.photoStorage.deletePhoto(current)
                                    draftPhotosCreated.remove(current)
                                }
                                photoPath = null
                            },
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Text(stringResource(R.string.device_photo_remove))
                        }
                    }
                }
            }

            // Name field
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.device_name_label)) },
                isError = name.isBlank(),
                supportingText = if (name.isBlank()) {
                    { Text(stringResource(R.string.device_name_error)) }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Last uploaded program card (existing device)
            if (existingDevice != null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.device_last_program_section),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = formatLastProgramText(existingDevice),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (existingDevice.lastProgramId != null) {
                            FilledTonalButton(
                                onClick = { onProgramDevice(existingDevice, true) },
                                enabled = !sending,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.device_load_last_program))
                            }
                        }
                    }
                }
            }

            // IR configuration section
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.device_config_section),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    SettingsForm(
                        settings = draftConfig,
                        enabled = true,
                        onChange = { updated ->
                            carrierHz = updated.carrierHz
                            rounds = updated.rounds
                            gapMs = updated.gapMs
                            bitUs = updated.bitUs
                            startSymbol = updated.startSymbol
                        },
                    )
                }
            }

            // Action buttons
            Button(
                onClick = { saveAndFinish(activateAndOpenProgramming = false) },
                enabled = canSave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.device_save))
            }

            FilledTonalButton(
                onClick = { saveAndFinish(activateAndOpenProgramming = true) },
                enabled = canSave && !sending,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.device_save_and_program))
            }

            if (existingDevice != null) {
                OutlinedButton(
                    onClick = { showDeleteConfirm = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.device_delete))
                }
            }
        }
    }
}

@Composable
internal fun DevicePhoto(
    photoPath: String?,
    photoStorage: DevicePhotoStorage?,
    modifier: Modifier = Modifier,
    placeholderIcon: ImageVector = DeveloperBoardIcon,
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, photoPath, photoStorage) {
        value = if (photoPath != null && photoStorage != null) {
            photoStorage.loadBitmap(photoPath)
        } else {
            null
        }
    }

    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = stringResource(R.string.device_photo_description),
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = modifier,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = placeholderIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
    }
}

@Composable
private fun formatLastProgramText(device: Device): String {
    val name = device.lastProgramName ?: return stringResource(R.string.device_no_last_program)
    val uploadedAt = device.lastProgramUploadedAt
    if (uploadedAt == null) {
        return stringResource(R.string.device_last_program, name)
    }
    val formattedDate = remember(uploadedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(uploadedAt))
    }
    return stringResource(R.string.device_last_program_with_time, name, formattedDate)
}

@Preview(showBackground = true)
@Composable
private fun DevicesListContentPreview() {
    IRSendHexTheme {
        DevicesListContent(
            devices = listOf(
                Device(
                    id = 1L,
                    name = "Garage ATtiny85",
                    photoPath = null,
                    carrierHz = 38_000,
                    rounds = 3,
                    gapMs = 20,
                    bitUs = 500,
                    startSymbol = "4655",
                    lastProgramId = 1L,
                    lastProgramName = "blink 1.0",
                    lastProgramUploadedAt = 1_765_600_000_000L,
                ),
                Device(
                    id = 2L,
                    name = "Garden Lamp",
                    photoPath = null,
                    carrierHz = 36_000,
                    rounds = 2,
                    gapMs = 30,
                    bitUs = 490,
                    startSymbol = "1177",
                    lastProgramId = null,
                    lastProgramName = null,
                    lastProgramUploadedAt = null,
                ),
            ),
            selectedDeviceId = 1L,
            photoStorage = null,
            sending = false,
            databaseError = null,
            onAddDevice = {},
            onEditDevice = {},
            onProgramDevice = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun DevicesListEmptyPreview() {
    IRSendHexTheme {
        DevicesListContent(
            devices = emptyList(),
            selectedDeviceId = null,
            photoStorage = null,
            sending = false,
            databaseError = null,
            onAddDevice = {},
            onEditDevice = {},
            onProgramDevice = {},
        )
    }
}
