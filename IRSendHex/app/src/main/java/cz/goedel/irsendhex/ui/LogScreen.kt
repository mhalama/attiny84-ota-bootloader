package cz.goedel.irsendhex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.goedel.irsendhex.MainViewModel
import cz.goedel.irsendhex.R

/** The log of the transfers and, when switched on, of the messages the chips advertise. */
@Composable
fun LogScreen(
    vm: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val upload by vm.rf24State.collectAsState()
    val logging by vm.deviceLogEnabled.collectAsState()
    var denied by rememberSaveable { mutableStateOf(false) }
    val requestRadio = rememberBlePermissions { denied = !it }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.log_title), style = MaterialTheme.typography.headlineMedium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.device_log),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = logging,
                onCheckedChange = { on ->
                    if (on) requestRadio { granted -> if (granted) vm.setDeviceLog(true) }
                    else vm.setDeviceLog(false)
                },
            )
        }
        Text(
            stringResource(R.string.device_log_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (denied) {
            Text(stringResource(R.string.ble_permission_missing), color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(onClick = vm::clearLog, enabled = upload.log.isNotEmpty()) {
            Text(stringResource(R.string.log_clear))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
            items(upload.log.asReversed()) {
                Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}
