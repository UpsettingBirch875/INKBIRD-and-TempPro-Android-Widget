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
import android.text.format.DateFormat
import android.util.Log
import java.util.Date

/**
 * Background reader for the widget. It never connects to a thermometer on its own:
 * every few seconds it looks at the Bluetooth connections TempPro and INKBIRD have
 * open, joins those 15 seconds after they appear, and reads along without holding them.
 * It also steps out regularly and rejoins only if the link stays up without it, so even
 * on a phone that lets it hold a link, a thermometer is never kept from its app for long.
 *
 * Each column can be several devices at once: INKBIRD hubs and thermometers on the
 * left, ThermoPro thermometers on the right. A column's probes are shown together.
 */
@SuppressLint("MissingPermission") // checked in hasPermission() before any Bluetooth call
class ProbeService : Service() {

    private class Joined(val key: String, val client: GattClient, val since: Long = System.currentTimeMillis())

    private val handler = Handler(Looper.getMainLooper())
    private val joined = mutableMapOf<String, Joined>()                 // by device address
    /** Each brand's latest probes, by device address. */
    private val probesByDevice = mapOf(
        ProbeStore.TEMPPRO to linkedMapOf<String, List<ProbeReading>>(),
        ProbeStore.INKBIRD to linkedMapOf<String, List<ProbeReading>>(),
    )
    /** Connected devices that turned out not to be a thermometer; not checked again this run. */
    private val notOurs = mutableSetOf<String>()
    /** When each connection was first seen. The widget joins only once the app has had time to set it up. */
    private val firstSeen = mutableMapOf<String, Long>()
    private var idleSince = 0L
    private var lastWidgetPush = 0L

    private val bt get() = getSystemService(BluetoothManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android requires this promptly after startForegroundService.
        runCatching { startInForeground() }.onFailure { stopSelf(); return START_NOT_STICKY }
        Custom.init(this)
        if (intent?.action == ACTION_STOP || !hasPermission() || !Custom.readAlong()) {
            shutdown(); return START_NOT_STICKY
        }
        if (!ProbeStore.running) {
            ProbeStore.running = true
            ProbeStore.load(this)
            ProbeStore.addListener(onStoreChanged)
            for ((key, _) in ProbeStore.all()) ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.WAITING) }
            idleSince = System.currentTimeMillis()
            handler.post(watch)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }

    private fun hasPermission() = bluetoothAllowed()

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
            InkbirdProtocol.isNameMatch(name) -> ProbeStore.INKBIRD
            ThermoProClient.isNameMatch(name) -> ProbeStore.TEMPPRO
            // TempPro reconnects by address without searching first, so after a phone or
            // Bluetooth restart Android may not know a thermometer's name. Fall back to
            // the address it had before.
            else -> ProbeStore.keyForAddress(d.address)
        }
    }

    private fun check() {
        if (!ProbeStore.running) return
        if (!hasPermission()) { shutdown(); return }
        // Every app's open connections on this phone, not just ours.
        val connected = runCatching { bt.getConnectedDevices(BluetoothProfile.GATT) }.getOrDefault(emptyList())
        val now = System.currentTimeMillis()

        // A connection that has ended: let go of it straight away.
        val addresses = connected.map { it.address }.toSet()
        firstSeen.keys.retainAll(addresses)
        joined.entries.filter { it.key !in addresses }.forEach { (address, j) -> left(address, j.client) }
        // A device whose link ended while the widget had stepped out: drop its temps.
        for ((key, byDevice) in probesByDevice) {
            if (byDevice.keys.retainAll(addresses) && byDevice.isNotEmpty()) {
                ProbeStore.update(this, key) { it.copy(probes = merged(key)) }
            }
        }

        // Safety net: step out of every connection regularly, even a ride-along one, in
        // case this phone lets the widget hold it after all. Then rejoin only once the link
        // has stayed up for SETTLE_MS without the widget, i.e. an app really holds it. If
        // nobody does, the link drops and the thermometer is free for its app to find.
        joined.entries.filter { (_, j) -> now - j.since >= if (j.client.ridesAlong) RIDE_ALONG_MS else HOLDING_MS }
            .forEach { (address, j) ->
                j.client.close()
                joined.remove(address)
                firstSeen[address] = now // its last temps stay on the widget meanwhile
            }
        // Which brands still have a link up (the widget keeps their last temps meanwhile).
        val linkedBrands = connected.filter { it.address !in notOurs }.mapNotNull { keyFor(it) }.toSet()

        var anyThermometer = false
        for (d in connected) {
            if (d.address in notOurs) continue
            val key = keyFor(d)
            if (key != null) anyThermometer = true
            if (d.address in joined) continue
            // Give the official app time to finish setting up its connection (security
            // check, service discovery, turning on updates) before the widget joins.
            val seen = firstSeen.getOrPut(d.address) { now }
            if (now - seen < SETTLE_MS) continue
            when {
                key != null -> join(key, d, known = true)
                // A connection we can't put a name to may still be a ThermoPro: join it
                // and look for a ThermoPro Bluetooth service. Reading only, so harmless if not.
                runCatching { d.name }.getOrNull() == null -> join(ProbeStore.TEMPPRO, d, known = false)
                else -> notOurs += d.address
            }
        }
        for ((key, _) in ProbeStore.all()) {
            if (key !in linkedBrands && joined.values.none { it.key == key } &&
                ProbeStore.get(key).status != ProbeStore.Status.WAITING
            ) {
                ProbeStore.update(this, key) { it.copy(status = ProbeStore.Status.WAITING, probes = emptyList()) }
            }
        }
        writeStatus(connected)

        // Nothing to mirror for a while (cook over, apps closed): stop and clear the notification.
        if (anyThermometer) idleSince = now
        else if (now - idleSince > IDLE_STOP_MS) shutdown()
    }

    private fun join(key: String, device: BluetoothDevice, known: Boolean) {
        val address = device.address
        Log.i(GattClient.TAG, "joining $key $address known=$known")
        val name = runCatching { device.name }.getOrNull()
        // An INKBIRD model is known by its name, or by what it was the last time.
        // (Version 2.6 saved no model; then it was the ING14, the only one 2.6 read.)
        val model = if (key == ProbeStore.INKBIRD) {
            val saved = Custom.deviceModelOrNull(address)
            InkbirdProtocol.modelFor(name)
                ?: InkbirdProtocol.MODELS.firstOrNull { it.label == saved }
                ?: if (saved == null) InkbirdProtocol.MODELS[0] else null
        } else null
        if (key == ProbeStore.INKBIRD && model == null) { notOurs += address; return }
        val onUpdate = { list: List<ProbeReading> ->
            ProbeStore.rememberAddress(this, key, address)
            if (model != null) {
                Custom.rememberDevice(address, model.label, model.probes)
            } else {
                val slots = (joined[address]?.client as? ThermoProClient)?.slotCount ?: 0
                Custom.rememberDevice(address, name, maxOf(slots, list.maxOfOrNull { it.number } ?: 0))
            }
            publish(key, address, list)
        }
        val onAlarm = { n: Int, alarm: Alarm? ->
            Custom.setAlarm(address, n, alarm)
            ProbeStore.update(this, key) { it } // redraw with the new alarm
        }
        val onGone = { c: GattClient -> left(address, c) }
        val onWrong = { c: GattClient ->
            c.close()
            if (joined[address]?.client === c) joined.remove(address)
            if (!known) notOurs += address
        }
        val client = when (key) {
            ProbeStore.INKBIRD -> InkbirdClient(this, device, model!!, onUpdate, onGone, onWrong)
            else -> ThermoProClient(this, device, onUpdate, onAlarm, onGone, onWrong)
        }
        joined[address] = Joined(key, client)
        client.connect()
    }

    private fun publish(key: String, address: String, list: List<ProbeReading>) {
        probesByDevice.getValue(key)[address] = list
        val probes = merged(key)
        ProbeStore.update(this, key) {
            it.copy(status = ProbeStore.Status.LIVE, probes = probes, updatedAt = System.currentTimeMillis())
        }
    }

    /**
     * All of a brand's probes, in a fixed order (by device, then probe). Each probe keeps
     * its own device and number, so its name, icon and alarm follow it.
     */
    private fun merged(key: String): List<ProbeReading> =
        probesByDevice.getValue(key).toSortedMap().values.flatten()

    private fun left(address: String, c: GattClient) {
        c.close()
        val j = joined[address]
        if (j?.client !== c) return
        joined.remove(address)
        if (!ProbeStore.running) return
        probesByDevice[j.key]?.remove(address)
        if (joined.values.any { it.key == j.key }) {
            ProbeStore.update(this, j.key) { it.copy(probes = merged(j.key)) }
            return
        }
        ProbeStore.update(this, j.key) { it.copy(status = ProbeStore.Status.WAITING, probes = emptyList()) }
    }

    /** What the widget can see, for the status screen behind the Probe Temps icon. */
    private fun writeStatus(connected: List<BluetoothDevice>) {
        val sb = StringBuilder("Checked at ${DateFormat.getTimeFormat(this).format(Date())}\n\n")
        sb.append("Bluetooth connections on this phone:\n")
        if (connected.isEmpty()) sb.append("  none\n")
        connected.forEach { d ->
            val name = runCatching { d.name }.getOrNull() ?: "(no name)"
            sb.append("  $name  ${d.address}\n")
        }
        for ((key, dev) in ProbeStore.all()) {
            sb.append("\n${dev.title}:\n")
            val mine = joined.entries.filter { it.value.key == key }
            if (mine.isEmpty()) sb.append("  not joined\n")
            firstSeen.filter { (a, t) -> a !in joined && ProbeStore.keyForAddress(a) == key && t > 0 }.forEach { (a, _) ->
                sb.append("  waiting for the app to finish connecting ($a)\n")
            }
            mine.forEach { (address, j) ->
                val c = j.client
                sb.append("  ${c.state}, ${c.tag} ($address)\n")
                sb.append("  connection: ${if (c.ridesAlong) "rides along (never holds it)" else "normal (holds it; steps out every 30 s)"}\n")
                sb.append("  joined ${(System.currentTimeMillis() - j.since) / 1000} s ago\n")
                sb.append("  messages received: ${c.messages}\n")
                if (c.lastData.isNotEmpty()) sb.append("  last: ${c.lastData}\n")
                if (c.kinds.size > 1) {
                    sb.append("  by kind:\n")
                    c.kinds.forEach { (k, v) -> sb.append("   $k ×${v.first}: ${v.second}\n") }
                }
            }
        }
        ProbeStore.setStatusText(this, sb.toString())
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
        joined.values.forEach { it.client.close() }
        joined.clear()
        probesByDevice.values.forEach { it.clear() }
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
            .setContentText("Stops by itself when TempPro and INKBIRD disconnect")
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
        /** Wait this long after a link appears (or after stepping out) before joining. */
        private const val SETTLE_MS = 15_000L
        /** Step out of a ride-along connection this often (it shouldn't hold the link; this is a safety net). */
        private const val RIDE_ALONG_MS = 60_000L
        /** Step out of a normal connection (it does hold the link) this often. */
        private const val HOLDING_MS = 30_000L
        private const val IDLE_STOP_MS = 15 * 60_000L

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, ProbeService::class.java))
    }
}
