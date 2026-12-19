package com.probetemps

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Background reader for the widget. It never connects to a thermometer on its own:
 * every few seconds it looks at the Bluetooth connections Temp Pro and INKBIRD have
 * open, joins those, and reads along. Every 30 seconds it steps out and only rejoins
 * if the official app is still connected, so it never keeps a thermometer to itself
 * and the official app can always find it again.
 */
@SuppressLint("MissingPermission") // checked in hasPermission() before any Bluetooth call
class ProbeService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val clients = mutableMapOf<String, GattClient>()
    private var idleSince = 0L
    private var lastWidgetPush = 0L

    private val bt get() = getSystemService(BluetoothManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android requires this promptly after startForegroundService.
        runCatching { startInForeground() }.onFailure { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == ACTION_STOP || !hasPermission()) {
            shutdown(); return START_NOT_STICKY
        }
        if (!ProbeStore.running) {
            ProbeStore.running = true
            ProbeStore.load(this)
            ProbeStore.addListener(onStoreChanged)
            for ((key, _) in ProbeStore.all()) ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.WAITING) }
            idleSince = System.currentTimeMillis()
            handler.post(watch)
            handler.postDelayed(stepOut, STEP_OUT_MS)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // ---- follow the official apps' connections ----
    private val watch = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, 5_000)
        }
    }

    private fun keyFor(d: BluetoothDevice): String? {
        val name = runCatching { d.name }.getOrNull()
        return when {
            Ing14Protocol.isNameMatch(name) -> ProbeStore.INKBIRD
            TempSpikeProtocol.isNameMatch(name) -> ProbeStore.TEMPSPIKE
            else -> null
        }
    }

    private fun check() {
        if (!ProbeStore.running) return
        if (!hasPermission()) { shutdown(); return }
        // Every app's open connections on this phone, not just ours.
        val linked = runCatching { bt.getConnectedDevices(BluetoothProfile.GATT) }.getOrDefault(emptyList())
            .mapNotNull { d -> keyFor(d)?.let { it to d } }
            .toMap()

        for ((key, device) in linked) {
            if (key !in clients) join(key, device)
        }
        for ((key, _) in ProbeStore.all()) {
            if (key !in linked && key !in clients && ProbeStore.get(key).status != ProbeStore.Status.WAITING) {
                ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.WAITING, probes = emptyList()) }
            }
        }

        // Nothing to mirror for a while (cook over, apps closed): stop and clear the notification.
        val now = System.currentTimeMillis()
        if (linked.isNotEmpty()) idleSince = now
        else if (now - idleSince > IDLE_STOP_MS) shutdown()
    }

    private fun join(key: String, device: BluetoothDevice) {
        Log.i(GattClient.TAG, "joining $key ${device.address}")
        val onUpdate = { list: List<ProbeReading> ->
            ProbeStore.update(this, key) {
                it.copy(status = ProbeStore.Status.LIVE, probes = list, updatedAt = System.currentTimeMillis())
            }
        }
        val onGone = { c: GattClient -> left(key, c) }
        clients[key] = when (key) {
            ProbeStore.INKBIRD -> Ing14Client(this, device, onUpdate, onGone)
            else -> TempSpikeClient(this, device, onUpdate, onGone)
        }.also { it.connect() }
    }

    private fun left(key: String, c: GattClient) {
        c.close()
        if (clients[key] === c) clients.remove(key)
        if (ProbeStore.running) ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.WAITING, probes = emptyList()) }
    }

    /** Step out of every connection; [check] rejoins the ones an official app still holds. */
    private val stepOut = object : Runnable {
        override fun run() {
            if (clients.isNotEmpty()) {
                clients.values.forEach { it.close() }
                clients.clear()
                handler.removeCallbacks(watch)
                handler.postDelayed(watch, 3_000) // give Android a moment to drop a link nobody else holds
            }
            handler.postDelayed(this, STEP_OUT_MS)
        }
    }

    // ---- lifecycle ----
    private fun shutdown() {
        stopEverything()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopEverything() {
        if (!ProbeStore.running) return
        ProbeStore.running = false
        handler.removeCallbacksAndMessages(null)
        clients.values.forEach { it.close() }
        clients.clear()
        ProbeStore.removeListener(onStoreChanged)
        for ((key, _) in ProbeStore.all()) {
            ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.OFF, probes = emptyList()) }
        }
        ProbeWidget.updateAll(this)
    }

    private val pushWidget = Runnable { lastWidgetPush = System.currentTimeMillis(); ProbeWidget.updateAll(this) }

    private val onStoreChanged: () -> Unit = {
        handler.post {
            // Redraw at most every 2 seconds to spare the battery.
            val wait = 2_000 - (System.currentTimeMillis() - lastWidgetPush)
            handler.removeCallbacks(pushWidget)
            if (wait <= 0) pushWidget.run() else handler.postDelayed(pushWidget, wait)
        }
    }

    // ---- the notification Android requires for background Bluetooth ----
    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Widget reader", NotificationManager.IMPORTANCE_MIN))
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ProbeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_probe)
            .setContentTitle("Probe Temps widget is reading along")
            .setContentText("Stops by itself when Temp Pro and INKBIRD disconnect")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    companion object {
        const val ACTION_STOP = "com.probetemps.STOP"
        private const val CHANNEL = "reader"
        private const val NOTIF_ID = 1
        private const val STEP_OUT_MS = 30_000L
        private const val IDLE_STOP_MS = 15 * 60_000L

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, ProbeService::class.java))
    }
}
