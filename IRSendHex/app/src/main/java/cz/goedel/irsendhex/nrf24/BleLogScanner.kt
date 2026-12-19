package cz.goedel.irsendhex.nrf24

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.location.LocationManager
import android.os.Build
import androidx.core.location.LocationManagerCompat

/** The caller must hold BLUETOOTH_SCAN. */
@SuppressLint("MissingPermission")
class BleLogScanner(
    context: Context,
    private val repository: TransferRepository,
) : LogScanner {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val locationManager = context.getSystemService(LocationManager::class.java)
    private var scanner: BluetoothLeScanner? = null
    private var callback: ScanCallback? = null

    override fun start(onData: (ByteArray) -> Unit, onError: (String) -> Unit): Boolean {
        val available = manager.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (available == null) {
            repository.log("Turn Bluetooth on")
            return false
        }
        if (Build.VERSION.SDK_INT < 31 && !LocationManagerCompat.isLocationEnabled(locationManager)) {
            repository.log("Turn Location on: Android 11 needs it to receive BLE scan results")
            return false
        }
        val created = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (result.device.address != FrameProtocol.DEVICE_ADDRESS) return
                result.scanRecord?.getManufacturerSpecificData(FrameProtocol.MAGIC)?.let(onData)
            }

            override fun onScanFailed(errorCode: Int) = onError("Scanning failed (error $errorCode)")
        }
        // a filter keeps results coming with the screen off
        val filter = ScanFilter.Builder()
            .setManufacturerData(FrameProtocol.MAGIC, ByteArray(0))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        available.startScan(listOf(filter), settings, created)
        scanner = available
        callback = created
        return true
    }

    override fun stop() {
        // throws if Bluetooth was switched off meanwhile
        callback?.let { runCatching { scanner?.stopScan(it) } }
        callback = null
    }
}
