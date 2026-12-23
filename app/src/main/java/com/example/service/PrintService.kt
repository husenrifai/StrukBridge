package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.PrintConfig
import com.example.data.PrintPreferences
import com.example.network.FirebaseQueueClient
import com.example.network.PrintJob
import com.example.network.SseEvent
import com.example.printer.BluetoothPrinterClient
import com.example.printer.EscPosFormatter
import com.example.printer.PrintResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * Foreground Service hemat baterai & real-time menggunakan streaming Server-Sent Events (SSE)
 * ke Firebase Realtime Database (`Accept: text/event-stream`), tanpa SDK Firebase berat.
 * WakeLock hanya diambil sebentar saat benar-benar mengirim byte ke printer Bluetooth.
 */
class PrintService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var streamJob: Job? = null
    private lateinit var preferences: PrintPreferences
    private lateinit var queueClient: FirebaseQueueClient
    private lateinit var printerClient: BluetoothPrinterClient

    // Mencegah key yang baru saja dicetak tercetak ulang bila event duplikat tiba bersamaan
    private val recentlyPrintedKeys: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    override fun onCreate() {
        super.onCreate()
        preferences = PrintPreferences(applicationContext)
        queueClient = FirebaseQueueClient()
        printerClient = BluetoothPrinterClient(applicationContext)
        PrintStateStore.ensureInitialized(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServiceGracefully()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                if (streamJob?.isActive == true) {
                    PrintStateStore.appendLog("Memuat ulang stream SSE dengan pengaturan baru…", LogLevel.INFO)
                    restartStreamLoop()
                    return START_STICKY
                }
                startInForeground("Menghubungkan stream SSE…")
                PrintStateStore.setServiceRunning(applicationContext, running = true)
                startStreamLoop()
                return START_STICKY
            }
            else -> {
                startInForeground("Menghubungkan stream SSE…")
                PrintStateStore.setServiceRunning(applicationContext, running = true)
                startStreamLoop()
                return START_STICKY
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        PrintStateStore.recordError(
            applicationContext,
            "Batas waktu background Android tercapai. Silakan aktifkan ulang service.",
        )
        stopServiceGracefully()
    }

    override fun onDestroy() {
        queueClient.cancelActiveStream()
        streamJob?.cancel()
        streamJob = null
        PrintStateStore.setServiceRunning(applicationContext, running = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun restartStreamLoop() {
        queueClient.cancelActiveStream()
        streamJob?.cancel()
        streamJob = null
        startStreamLoop()
    }

    private fun startStreamLoop() {
        if (streamJob?.isActive == true) return
        streamJob = serviceScope.launch {
            var backoffMs = INITIAL_RETRY_MS
            while (isActive) {
                val config = preferences.loadConfig()
                val queueUrl = config.monitoredUrl

                if (!PrintConfig.isValidHttpUrl(config.firebaseBaseUrl) || config.cleanAdminId.isEmpty()) {
                    val msg = "Pengaturan URL Firebase / ID Admin belum valid"
                    PrintStateStore.recordError(applicationContext, msg)
                    updateNotification(msg)
                    delay(CONFIG_ERROR_RETRY_MS)
                    continue
                }

                var receivedValidEvent = false
                var authOrConfigError = false

                queueClient.listenStream(
                    queueUrl = queueUrl,
                    isActive = { isActive },
                    onEvent = { event ->
                        when (event) {
                            is SseEvent.Connected -> {
                                receivedValidEvent = true
                                PrintStateStore.recordStreamConnected(applicationContext)
                                PrintStateStore.appendLog(
                                    "Stream SSE terhubung (Admin: ${config.cleanAdminId})",
                                    LogLevel.INFO,
                                )
                                updateNotification(
                                    "SSE Aktif • Admin: ${config.cleanAdminId} • Real-time",
                                )
                            }

                            is SseEvent.KeepAlive -> {
                                receivedValidEvent = true
                                PrintStateStore.recordHeartbeat(applicationContext)
                            }

                            is SseEvent.JobsReceived -> {
                                receivedValidEvent = true
                                handleIncomingJobs(config, event.jobs)
                            }

                            is SseEvent.StreamError -> {
                                authOrConfigError = event.isAuthOrConfigError
                                PrintStateStore.recordError(applicationContext, event.message)
                                updateNotification("SSE terputus • Mencoba ulang…")
                            }
                        }
                    },
                )

                if (!isActive) break

                backoffMs = when {
                    authOrConfigError -> CONFIG_ERROR_RETRY_MS
                    receivedValidEvent -> INITIAL_RETRY_MS
                    else -> (backoffMs * 2).coerceAtMost(MAX_RETRY_MS)
                }

                PrintStateStore.appendLog(
                    "Menyambung ulang SSE dalam ${backoffMs / 1000} dtk…",
                    LogLevel.INFO,
                )
                delay(backoffMs)
            }
        }
    }

    private fun handleIncomingJobs(config: PrintConfig, jobs: List<PrintJob>) {
        val pendingJobs = jobs.filterNot { recentlyPrintedKeys.contains(it.key) }
        if (pendingJobs.isEmpty()) return

        PrintStateStore.setPendingCount(pendingJobs.size)
        var remaining = pendingJobs.size

        for (job in pendingJobs) {
            processJob(config, job)
            remaining = (remaining - 1).coerceAtLeast(0)
            PrintStateStore.setPendingCount(remaining)
        }
    }

    private fun processJob(config: PrintConfig, job: PrintJob) {
        val summary = (job.title ?: job.text.lineSequence().firstOrNull() ?: job.key)
            .trim()
            .take(36)

        if (config.printerMac.isBlank()) {
            val msg = "Antrean masuk ($summary), tetapi printer belum dipilih"
            PrintStateStore.recordError(applicationContext, msg)
            updateNotification(msg)
            return
        }

        // WakeLock singkat hanya saat mengirim data ke printer Bluetooth
        val printWakeLock = acquirePrintWakeLock()
        try {
            PrintStateStore.setPrinting(summary)
            updateNotification("Mencetak: $summary")

            val bytes = EscPosFormatter.buildReceiptBytes(
                title = job.title,
                bodyText = job.text,
            )

            when (val printResult = printerClient.printBytes(config.printerMac, bytes)) {
                is PrintResult.Success -> {
                    rememberPrintedKey(job.key)
                    val itemUrl = PrintConfig.buildItemUrl(
                        baseUrl = config.firebaseBaseUrl,
                        adminId = config.cleanAdminId,
                        key = job.key,
                    )
                    val deleteResult = queueClient.deleteItem(itemUrl)
                    if (deleteResult.isSuccess) {
                        PrintStateStore.recordPrintSuccess(applicationContext, summary)
                        updateNotification("SSE Aktif • Terakhir: $summary")
                    } else {
                        val err = "Cetak OK, tapi gagal hapus antrean (${job.key}): " +
                            (deleteResult.exceptionOrNull()?.message ?: "error")
                        PrintStateStore.recordError(applicationContext, err)
                        updateNotification("Peringatan: gagal hapus antrean")
                    }
                }

                is PrintResult.Error -> {
                    PrintStateStore.recordError(applicationContext, printResult.message)
                    updateNotification("Printer error • Siap coba ulang")
                }
            }
        } finally {
            releaseWakeLock(printWakeLock)
        }
    }

    private fun rememberPrintedKey(key: String) {
        if (recentlyPrintedKeys.size > 100) {
            recentlyPrintedKeys.clear()
        }
        recentlyPrintedKeys.add(key)
    }

    private fun startInForeground(contentText: String) {
        val notification = buildNotification(contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val hasBtConnect = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.BLUETOOTH_CONNECT,
                ) == PackageManager.PERMISSION_GRANTED
                if (hasBtConnect) {
                    serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                }
            }
            try {
                startForeground(NOTIFICATION_ID, notification, serviceType)
            } catch (_: SecurityException) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopServiceGracefully() {
        queueClient.cancelActiveStream()
        streamJob?.cancel()
        streamJob = null
        PrintStateStore.setServiceRunning(applicationContext, running = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, PrintService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notif_action_stop),
                stopPendingIntent,
            )
            .build()
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun acquirePrintWakeLock(): PowerManager.WakeLock? {
        return try {
            val powerManager = getSystemService(PowerManager::class.java)
            powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "StrukBridge::PrintJobWakeLock",
            )?.apply {
                setReferenceCounted(false)
                acquire(30_000L)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun releaseWakeLock(lock: PowerManager.WakeLock?) {
        try {
            if (lock?.isHeld == true) lock.release()
        } catch (_: Exception) {
            // Abaikan
        }
    }

    companion object {
        const val CHANNEL_ID = "strukbridge_channel"
        const val NOTIFICATION_ID = 1001

        private const val INITIAL_RETRY_MS = 3_000L
        private const val MAX_RETRY_MS = 30_000L
        private const val CONFIG_ERROR_RETRY_MS = 15_000L

        const val ACTION_START = "com.example.service.ACTION_START"
        const val ACTION_STOP = "com.example.service.ACTION_STOP"
        const val ACTION_RELOAD = "com.example.service.ACTION_RELOAD"

        fun start(context: Context) {
            val intent = Intent(context, PrintService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun reload(context: Context) {
            val intent = Intent(context, PrintService::class.java).apply {
                action = ACTION_RELOAD
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PrintService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
