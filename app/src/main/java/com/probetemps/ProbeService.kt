package com.probetemps

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Keeps the Bluetooth connections to both thermometers open while you cook,
 * and pushes each new reading to the Home screen widget.
 */
@SuppressLint("MissingPermission") // MainActivity asks for the permissions before starting this
class ProbeService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var ing14: Ing14Client? = null
    private var tempSpike: TempSpikeClient? = null
    private var scanning = false
    private var lastWidgetPush = 0L

    private val adapter get() = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PAUSE && ProbeStore.running) {
            pause()
            return START_STICKY
        }
        if (intent?.action == ACTION_RESUME && ProbeStore.running) {
            resume()
            return START_STICKY
        }
        startInForeground()
        if (!ProbeStore.running) {
            ProbeStore.running = true
            ProbeStore.load(this)
            for ((key, _) in ProbeStore.all()) {
                ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.SEARCHING) }
            }
            ProbeStore.addListener(onStoreChanged)
            startScan()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }

    private fun shutdown() {
        stopEverything()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Let go of both thermometers for a few minutes, then reconnect automatically. */
    private fun pause() {
        ProbeStore.pausedUntil = System.currentTimeMillis() + PAUSE_MS
        handler.removeCallbacksAndMessages(null)
        stopScan()
        ing14?.close(); ing14 = null
        tempSpike?.close(); tempSpike = null
        for ((key, _) in ProbeStore.all()) {
            ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.PAUSED) }
        }
        handler.postDelayed({ resume() }, PAUSE_MS)
    }

    private fun resume() {
        handler.removeCallbacksAndMessages(null)
        ProbeStore.pausedUntil = 0
        for ((key, _) in ProbeStore.all()) {
            ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.SEARCHING) }
        }
        // If the other app is still connected, the thermometer stays hidden and this keeps
        // looking until it is free again.
        startScan()
    }

    private fun stopEverything() {
        if (!ProbeStore.running) return
        ProbeStore.running = false
        ProbeStore.pausedUntil = 0
        handler.removeCallbacksAndMessages(null)
        stopScan()
        ing14?.close(); ing14 = null
        tempSpike?.close(); tempSpike = null
        ProbeStore.removeListener(onStoreChanged)
        for ((key, _) in ProbeStore.all()) {
            ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.OFF) }
        }
        ProbeWidget.updateAll(this)
    }

    // ---- scanning ----
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name
            when {
                ing14 == null && Ing14Protocol.isNameMatch(name) -> {
                    Log.i(GattClient.TAG, "found ING14 ${result.device.address}")
                    ProbeStore.update(this@ProbeService, ProbeStore.INKBIRD) { it.copy(status = ProbeStore.Status.CONNECTING) }
                    ing14 = Ing14Client(this@ProbeService, result.device,
                        onUpdate = { list -> onReadings(ProbeStore.INKBIRD, list) },
                        onDisconnected = { lost(it, ProbeStore.INKBIRD) }).also { it.connect() }
                }
                tempSpike == null && TempSpikeProtocol.isNameMatch(name) -> {
                    Log.i(GattClient.TAG, "found TempSpike $name ${result.device.address}")
                    ProbeStore.update(this@ProbeService, ProbeStore.TEMPSPIKE) {
                        it.copy(title = "TempSpike $name", status = ProbeStore.Status.CONNECTING)
                    }
                    tempSpike = TempSpikeClient(this@ProbeService, result.device,
                        onUpdate = { list -> onReadings(ProbeStore.TEMPSPIKE, list) },
                        onDisconnected = { lost(it, ProbeStore.TEMPSPIKE) }).also { it.connect() }
                }
            }
            if (ing14 != null && tempSpike != null) stopScan()
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(GattClient.TAG, "scan failed $errorCode")
            scanning = false
            handler.postDelayed({ startScan() }, 10_000)
        }
    }

    private fun startScan() {
        if (scanning || !ProbeStore.running || ProbeStore.paused()) return
        val scanner = adapter?.bluetoothLeScanner ?: run {
            handler.postDelayed({ startScan() }, 10_000); return // Bluetooth is off
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, scanCallback)
        scanning = true
        // Android limits long scans; restart periodically while something is still missing.
        handler.postDelayed({
            stopScan()
            if (ProbeStore.running && (ing14 == null || tempSpike == null)) handler.postDelayed({ startScan() }, 2_000)
        }, 25_000)
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
    }

    // ---- readings ----
    private fun onReadings(key: String, list: List<ProbeReading>) {
        ProbeStore.update(this, key) {
            it.copy(status = ProbeStore.Status.CONNECTED, probes = list, updatedAt = System.currentTimeMillis())
        }
    }

    private fun lost(client: GattClient, key: String) {
        client.close()
        if (client === ing14) ing14 = null
        if (client === tempSpike) tempSpike = null
        if (!ProbeStore.running) return
        ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.LOST) }
        handler.postDelayed({ startScan() }, 3_000)
    }

    private val onStoreChanged: () -> Unit = {
        handler.post {
            refreshNotification()
            val now = System.currentTimeMillis()
            if (now - lastWidgetPush > 2_000) {
                lastWidgetPush = now
                ProbeWidget.updateAll(this)
            } else {
                handler.removeCallbacks(pushWidget)
                handler.postDelayed(pushWidget, 2_000)
            }
        }
    }
    private val pushWidget = Runnable { lastWidgetPush = System.currentTimeMillis(); ProbeWidget.updateAll(this) }

    // ---- notification ----
    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Probe connection", NotificationManager.IMPORTANCE_LOW)
        )
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun refreshNotification() {
        if (!ProbeStore.running) return
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val useF = ProbeStore.useF(this)
        val summary = ProbeStore.all().joinToString("   ") { (_, d) ->
            val temps = d.probes.filter { it.present }.joinToString(" ") { "P${it.number} ${ProbeStore.format(it.tipC, useF)}" }
            "${d.title.substringBefore(' ')}: ${temps.ifEmpty { statusWord(d.status) }}"
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val pauseOrResume = if (ProbeStore.paused())
            Notification.Action.Builder(null, "Resume now", PendingIntent.getService(
                this, 3, Intent(this, ProbeService::class.java).setAction(ACTION_RESUME), PendingIntent.FLAG_IMMUTABLE)).build()
        else
            Notification.Action.Builder(null, "Pause 5 min", PendingIntent.getService(
                this, 2, Intent(this, ProbeService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE)).build()
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ProbeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_probe)
            .setContentTitle(if (ProbeStore.paused()) "Paused so the thermometer apps can connect" else "Reading probe temps")
            .setContentText(summary)
            .setStyle(Notification.BigTextStyle().bigText(summary))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(pauseOrResume)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.probetemps.STOP"
        const val ACTION_PAUSE = "com.probetemps.PAUSE"
        const val ACTION_RESUME = "com.probetemps.RESUME"
        const val PAUSE_MS = 5 * 60_000L
        private const val CHANNEL = "probe"
        private const val NOTIF_ID = 1

        fun statusWord(s: ProbeStore.Status) = when (s) {
            ProbeStore.Status.OFF -> "Off"
            ProbeStore.Status.SEARCHING -> "Searching"
            ProbeStore.Status.CONNECTING -> "Connecting"
            ProbeStore.Status.CONNECTED -> "Connected"
            ProbeStore.Status.LOST -> "Reconnecting"
            ProbeStore.Status.PAUSED -> "Paused"
        }

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ProbeService::class.java))
        }

        fun pause(ctx: Context) {
            ctx.startService(Intent(ctx, ProbeService::class.java).setAction(ACTION_PAUSE))
        }

        fun resume(ctx: Context) {
            ctx.startService(Intent(ctx, ProbeService::class.java).setAction(ACTION_RESUME))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ProbeService::class.java).setAction(ACTION_STOP))
        }
    }
}
