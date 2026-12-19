package cz.goedel.irsendhex.nrf24

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.location.LocationManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import android.os.Handler
import android.os.Looper

/**
 * Advertises one payload at a time and reports ACKs. Use from the main thread only.
 * The caller must hold BLUETOOTH_ADVERTISE and BLUETOOTH_SCAN.
 */
@SuppressLint("MissingPermission")
class BleLink(
    context: Context,
    private val repository: TransferRepository,
    private val onAck: (Int) -> Unit,
    private val onError: (String) -> Unit,
) : FirmwareLink {
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private val handler = Handler(Looper.getMainLooper())
    private val locationManager = context.getSystemService(LocationManager::class.java)
    private val advertiser = adapter?.takeIf { it.isEnabled }?.bluetoothLeAdvertiser
    private val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner

    /** One advertising set; the stack allows one data update at a time per set. */
    private inner class Sender : AdvertisingSetCallback() {
        private var set: AdvertisingSet? = null
        private var busy = true
        private var dirty = false

        override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
            if (closed) return
            if (status != ADVERTISE_SUCCESS || advertisingSet == null) {
                // further sets are only a bonus: not every phone has room for them
                senders.remove(this)
                if (senders.isEmpty()) onError("Advertising failed to start (status $status)")
                return
            }
            set = advertisingSet
            busy = false
            if (dirty) push()
        }

        override fun onAdvertisingDataSet(advertisingSet: AdvertisingSet?, status: Int) {
            if (closed) return
            busy = false
            if (status != ADVERTISE_SUCCESS) repository.log("Updating data failed (status $status)")
            if (dirty) push()
        }

        fun update() {
            dirty = true
            if (!busy) push()
        }

        private fun push() {
            val current = set ?: return
            dirty = false
            busy = true
            current.setAdvertisingData(data(wanted))
        }
    }

    private val senders = mutableListOf<Sender>()
    private var wanted = ByteArray(0)
    private var closed = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (closed || result.device.address != FrameProtocol.DEVICE_ADDRESS) return
            val data = result.scanRecord?.getManufacturerSpecificData(FrameProtocol.MAGIC)
            FrameProtocol.ackIndex(data)?.let(onAck)
        }

        override fun onScanFailed(errorCode: Int) {
            if (!closed) onError("Scanning failed (error $errorCode)")
        }
    }

    /** Starts scanning and advertising; returns false when Bluetooth is unavailable. */
    override fun start(payload: ByteArray): Boolean {
        val advertiser = advertiser ?: return false
        val scanner = scanner ?: return false
        if (Build.VERSION.SDK_INT < 31 && !LocationManagerCompat.isLocationEnabled(locationManager)) {
            repository.log("Turn Location on: Android 11 needs it to receive BLE scan results")
            return false
        }

        // A filter keeps results coming with the screen off. The address is checked
        // in the callback, as hardware address filters assume a public address.
        val filter = ScanFilter.Builder()
            .setManufacturerData(FrameProtocol.MAGIC, ByteArray(0))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(listOf(filter), settings, scanCallback)

        // The chip misses most advertisements, so the same frame goes out from
        // several sets at once. Not connectable: the stack then adds no Flags field, which would push
        // the frame past the 32 bytes the nRF24L01+ can receive.
        val parameters = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)
            .setConnectable(false)
            .setScannable(false)
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
            .build()
        wanted = payload
        repeat(ADVERTISING_SETS) {
            val sender = Sender()
            senders += sender
            advertiser.startAdvertisingSet(
                parameters, data(payload), null, null, null, sender, handler,
            )
        }
        return true
    }

    /** Replaces the advertised payload, or re-submits the same one as a retry. */
    override fun send(payload: ByteArray) {
        wanted = payload
        senders.toList().forEach { it.update() }
    }

    private fun data(payload: ByteArray) = AdvertiseData.Builder()
        .setIncludeDeviceName(false)
        .setIncludeTxPowerLevel(false)
        .addManufacturerData(FrameProtocol.MAGIC, payload)
        .build()

    override fun close() {
        if (closed) return
        closed = true
        // both calls throw if Bluetooth was switched off meanwhile
        runCatching { scanner?.stopScan(scanCallback) }
        senders.forEach { runCatching { advertiser?.stopAdvertisingSet(it) } }
    }

    private companion object {
        const val ADVERTISING_SETS = 3
    }
}
