package cz.goedel.irsendhex.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** What the NRF24 upload and the device log need: BLE advertising and scanning. */
object BlePermissions {
    fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            // Android 11 delivers scan results only to apps that may know the location
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }

    fun granted(context: Context): Boolean = required().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
}

/** Asks for the BLE permissions when they are missing; see [rememberBlePermissions]. */
class BlePermissionRequest internal constructor(private val request: (then: (Boolean) -> Unit) -> Unit) {
    /** Runs [then] with true at once if the permissions are held, else after the user has answered. */
    operator fun invoke(then: (granted: Boolean) -> Unit = {}) = request(then)
}

private class Pending {
    var then: (Boolean) -> Unit = {}
}

/** [onResult] is told about every answer, whoever asked, with false when the user refused. */
@Composable
fun rememberBlePermissions(onResult: (granted: Boolean) -> Unit = {}): BlePermissionRequest {
    val context = LocalContext.current
    val currentResult by rememberUpdatedState(onResult)
    val pending = remember { Pending() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = BlePermissions.granted(context)
        currentResult(granted)
        pending.then(granted)
        pending.then = {}
    }
    return remember(launcher, context) {
        BlePermissionRequest { then ->
            if (BlePermissions.granted(context)) {
                currentResult(true)
                then(true)
            } else {
                pending.then = then
                launcher.launch(BlePermissions.required())
            }
        }
    }
}
