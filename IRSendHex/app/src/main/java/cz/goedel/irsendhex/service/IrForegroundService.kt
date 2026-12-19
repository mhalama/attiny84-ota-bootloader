package cz.goedel.irsendhex.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cz.goedel.irsendhex.LoadedFile
import cz.goedel.irsendhex.MainActivity
import cz.goedel.irsendhex.R
import cz.goedel.irsendhex.Status
import cz.goedel.irsendhex.Transport
import cz.goedel.irsendhex.socket.SocketServerState
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Foreground service of type `connectedDevice` that keeps the app, the TCP socket server
 * and an active IR transmission alive after the screen turns off (with PARTIAL_WAKE_LOCK and WifiLock).
 */
class IrForegroundService : Service() {
    private val controller: IrSessionController by inject()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private var isInForeground: Boolean = false

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val notificationManager: NotificationManager by lazy {
        getSystemService(NotificationManager::class.java)
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()

        val powerManager = getSystemService(PowerManager::class.java)
        wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
            setReferenceCounted(false)
        }

        val wifiManager = applicationContext.getSystemService(WifiManager::class.java)
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wifiManager?.createWifiLock(wifiMode, WIFI_LOCK_TAG)?.apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_SEND -> {
                controller.cancelSend()
                if (!isInForeground && !controller.shouldKeepAlive.value) {
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_STOP_SERVICE -> {
                controller.stopAll()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }

            else -> {
                // StartForeground must be called immediately after startForegroundService().
                enterForeground()

                if (intent == null) {
                    // Restart after the system killed the process (START_STICKY): restore the TCP server.
                    controller.startSocketServerIfIdle()
                }

                if (!controller.shouldKeepAlive.value) {
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }

                acquireWakeLock()
                startObservingState()
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observeJob?.cancel()
        serviceScope.cancel()
        releaseLocks()
        isInForeground = false
        isRunning = false
        super.onDestroy()
    }

    private fun enterForeground() {
        val notification = buildNotification(
            socketState = controller.socketState.value,
            status = controller.status.value,
            file = controller.file.value,
            logging = controller.deviceLogEnabled.value,
        )
        val serviceType = when {
            // Android 10 and 11 deliver BLE scan results in the background only to a "location" service
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Build.VERSION.SDK_INT < Build.VERSION_CODES.S ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else -> 0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        isInForeground = true
        isRunning = true
    }

    private fun startObservingState() {
        if (observeJob?.isActive == true) return
        observeJob = serviceScope.launch {
            combine(
                combine(
                    controller.socketState,
                    controller.status,
                    controller.file,
                    controller.shouldKeepAlive,
                    controller.notificationRefreshCounter,
                ) { socketState, status, file, keepAlive, _ ->
                    ServiceSnapshot(socketState, status, file, keepAlive, logging = false)
                },
                controller.deviceLogEnabled,
            ) { snapshot, logging -> snapshot.copy(logging = logging) }.collect { snapshot ->
                updateWifiLock(snapshot.socketState is SocketServerState.Listening)
                if (!snapshot.keepAlive) {
                    stopForegroundAndSelf()
                } else if (canPostNotifications()) {
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildNotification(snapshot.socketState, snapshot.status, snapshot.file, snapshot.logging),
                    )
                }
            }
        }
    }

    private fun stopForegroundAndSelf() {
        observeJob?.cancel()
        observeJob = null
        releaseLocks()
        if (isInForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isInForeground = false
        }
        isRunning = false
        stopSelf()
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        runCatching {
            val lock = wakeLock ?: return
            if (!lock.isHeld) {
                lock.acquire()
            }
        }
    }

    private fun updateWifiLock(active: Boolean) {
        runCatching {
            val lock = wifiLock ?: return
            if (active && !lock.isHeld) {
                lock.acquire()
            } else if (!active && lock.isHeld) {
                lock.release()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        socketState: SocketServerState,
        status: Status,
        file: LoadedFile?,
        logging: Boolean,
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelSendPendingIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, IrForegroundService::class.java).setAction(ACTION_CANCEL_SEND),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopServicePendingIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, IrForegroundService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val fileName = file?.let { loaded ->
            loaded.appInfo?.let { "${it.name} ${it.version}" } ?: loaded.name
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        when (status) {
            Status.Launching -> {
                builder
                    .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                    .setContentTitle(getString(R.string.notification_title_launching))
                    .setContentText(fileName ?: getString(R.string.launching))
                    .setProgress(0, 0, true)
                    .addAction(0, getString(R.string.notification_action_cancel_send), cancelSendPendingIntent)
                if (socketState is SocketServerState.Listening) {
                    builder.addAction(0, getString(R.string.notification_action_stop_service), stopServicePendingIntent)
                }
            }

            is Status.Sending -> {
                val p = status.progress
                val total = (p.rounds * p.messages).coerceAtLeast(1)
                val current = ((p.round - 1) * p.messages + p.message).coerceIn(0, total)
                val percent = (p.fraction * 100f).roundToInt().coerceIn(0, 100)
                val text = if (p.transport == Transport.NRF24) {
                    val block = getString(R.string.notification_text_sending_nrf24, p.message, p.messages)
                    if (!fileName.isNullOrBlank()) "$fileName – $block" else block
                } else if (!fileName.isNullOrBlank()) {
                    getString(R.string.notification_text_sending_with_file, fileName, p.round, p.rounds, p.message, p.messages)
                } else {
                    getString(R.string.notification_text_sending, p.round, p.rounds, p.message, p.messages)
                }
                builder
                    .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                    .setContentTitle(
                        getString(
                            if (p.transport == Transport.NRF24) R.string.notification_title_sending_nrf24
                            else R.string.notification_title_sending,
                            percent,
                        ),
                    )
                    .setContentText(text)
                    .setProgress(total, current, false)
                    .addAction(0, getString(R.string.notification_action_cancel_send), cancelSendPendingIntent)
                if (socketState is SocketServerState.Listening) {
                    builder.addAction(0, getString(R.string.notification_action_stop_service), stopServicePendingIntent)
                }
            }

            else -> {
                builder.setCategory(NotificationCompat.CATEGORY_SERVICE)
                if (socketState is SocketServerState.Listening) {
                    val endpoints = if (socketState.addresses.isEmpty()) {
                        "0.0.0.0:${socketState.port}"
                    } else {
                        socketState.addresses.joinToString(", ") { "$it:${socketState.port}" }
                    }
                    builder
                        .setContentTitle(getString(R.string.notification_title_listening))
                        .setContentText(getString(R.string.notification_text_listening, endpoints))
                } else if (logging) {
                    builder
                        .setContentTitle(getString(R.string.notification_title_log))
                        .setContentText(getString(R.string.notification_text_log))
                } else {
                    builder
                        .setContentTitle(getString(R.string.notification_title_starting))
                        .setContentText(getString(R.string.notification_text_starting))
                }
                builder.addAction(0, getString(R.string.notification_action_stop_service), stopServicePendingIntent)
            }
        }

        return builder.build()
    }

    private data class ServiceSnapshot(
        val socketState: SocketServerState,
        val status: Status,
        val file: LoadedFile?,
        val keepAlive: Boolean,
        val logging: Boolean,
    )

    companion object {
        private const val CHANNEL_ID = "ir_foreground_service"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_LOCK_TAG = "IRSendHex:IrForegroundService"
        private const val WIFI_LOCK_TAG = "IRSendHex:TcpSocketServer"

        const val ACTION_START = "cz.goedel.irsendhex.action.START"
        const val ACTION_CANCEL_SEND = "cz.goedel.irsendhex.action.CANCEL_SEND"
        const val ACTION_STOP_SERVICE = "cz.goedel.irsendhex.action.STOP_SERVICE"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun startIntent(context: Context): Intent =
            Intent(context, IrForegroundService::class.java).setAction(ACTION_START)
    }
}

class AndroidIrServiceController(
    private val context: Context,
) : IrServiceController {
    override fun start() {
        if (IrForegroundService.isRunning) return
        try {
            ContextCompat.startForegroundService(context, IrForegroundService.startIntent(context))
        } catch (_: IllegalStateException) {
            // Android 12+: ForegroundServiceStartNotAllowedException when started from the background.
        } catch (_: SecurityException) {
            // Protects against a crash when the FGS permission is missing.
        }
    }

    override fun stop() {
        if (!IrForegroundService.isRunning) return
        runCatching {
            context.stopService(Intent(context, IrForegroundService::class.java))
        }
    }
}
