package com.probetemps

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.content.Context
import android.util.Log
import java.util.UUID

/** INKBIRD ING14: handshake, then read the temps every 10 seconds. */
class Ing14Client(
    context: Context,
    device: BluetoothDevice,
    private val onUpdate: (List<ProbeReading>) -> Unit,
    onDisconnected: (GattClient) -> Unit,
) : GattClient(context, device, onDisconnected) {

    override val tag = "ING14"
    private val P = Ing14Protocol
    private var verified = false
    private var temps: List<Pair<Double?, Double?>> = emptyList()
    private var connected: List<Boolean>? = null
    private var batteries: List<Int?> = emptyList()

    private val poll = object : Runnable {
        override fun run() {
            char(P.SERVICE, P.TEMPS)?.let { read(it) }
            char(P.SERVICE, P.STATE)?.let { read(it) }
            handler.postDelayed(this, 10_000)
        }
    }

    private fun batteryChar() = char(P.SERVICE, P.BATTERY) ?: char(short16("180f"), P.BATTERY)

    private val batteryPoll = object : Runnable {
        override fun run() {
            batteryChar()?.let { read(it) }
            handler.postDelayed(this, 60_000)
        }
    }

    override fun onReady(g: BluetoothGatt) {
        val service = g.getService(P.SERVICE)
        if (service == null) {
            Log.w(TAG, "ING14 service not found"); return
        }
        requestMtu(185)
        for (uuid in P.NOTIFY_CHARS) service.getCharacteristic(uuid)?.let { enableNotify(it) }
        handler.postDelayed({ startHandshake() }, 800)
    }

    private fun startHandshake() {
        val cmd = char(P.SERVICE, P.COMMAND) ?: return
        write(cmd, P.REQUEST_CHALLENGE)
        // If the base answers by value instead of a notification, read it.
        handler.postDelayed({ if (!verified) read(cmd) }, 1500)
        // Retry the whole handshake if nothing worked.
        handler.postDelayed({ if (!verified) startHandshake() }, 8000)
    }

    override fun onValue(uuid: UUID, value: ByteArray) {
        when (uuid) {
            P.COMMAND -> {
                P.challengeFrom(value)?.let { challenge ->
                    val reply = P.verifyReply(challenge, System.currentTimeMillis())
                    handler.postDelayed({ char(P.SERVICE, P.COMMAND)?.let { write(it, reply) } }, 120)
                    return
                }
                if (P.isVerified(value) && !verified) {
                    verified = true
                    Log.i(TAG, "ING14 verified")
                    handler.post(batteryPoll)
                    handler.postDelayed(poll, 500)
                }
            }
            P.TEMPS -> { temps = P.parseTemps(value); publish() }
            P.STATE -> { connected = P.parseConnected(value); publish() }
            P.BATTERY -> { batteries = P.parseProbeBatteries(value); publish() }
        }
    }

    private fun publish() {
        val list = (0 until P.PROBES).map { i ->
            val t = temps.getOrNull(i)
            val hasTemp = t?.first != null || t?.second != null
            ProbeReading(
                number = i + 1,
                tipC = t?.first,
                ambientC = t?.second,
                present = connected?.getOrNull(i) ?: hasTemp,
                battery = batteries.getOrNull(i),
            )
        }
        onUpdate(list)
    }
}

/** ThermoPro TempSpike TP963: ask each probe for its temps every few seconds; also accept pushed readings. */
class TempSpikeClient(
    context: Context,
    device: BluetoothDevice,
    private val onUpdate: (List<ProbeReading>) -> Unit,
    onDisconnected: (GattClient) -> Unit,
) : GattClient(context, device, onDisconnected) {

    override val tag = "TempSpike"
    private val P = TempSpikeProtocol
    private val probes = MutableList(P.MAX_PROBES) { ProbeReading(number = it + 1) }
    private val seen = BooleanArray(P.MAX_PROBES)
    private var pendingIndex = -1

    private var lastHeard = 0L
    private val askNext = Runnable { askProbe(pendingIndex + 1) }

    // Like the Temp Pro app: ask once after connecting, then listen to the readings the
    // thermometer pushes by itself. Only ask again if it has gone quiet.
    private val watchdog = object : Runnable {
        override fun run() {
            if (System.currentTimeMillis() - lastHeard > 15_000) askProbe(0)
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onReady(g: BluetoothGatt) {
        val notify = char(P.SERVICE, P.NOTIFY)
        if (notify == null) {
            Log.w(TAG, "TempSpike service not found"); return
        }
        enableNotify(notify)
        lastHeard = System.currentTimeMillis()
        handler.postDelayed({ askProbe(0) }, 800)
        handler.postDelayed(watchdog, 10_000)
    }

    private fun askProbe(index: Int) {
        handler.removeCallbacks(askNext)
        if (index >= P.MAX_PROBES) { pendingIndex = -1; return }
        val w = char(P.SERVICE, P.WRITE) ?: return
        pendingIndex = index
        write(w, P.readProbe(index))
        handler.postDelayed(askNext, 1200) // no reply: move on
    }

    override fun onValue(uuid: UUID, value: ByteArray) {
        if (uuid != P.NOTIFY) return
        lastHeard = System.currentTimeMillis()
        when (val m = P.parse(value)) {
            is TempSpikeProtocol.Message.Reading -> {
                val i = pendingIndex
                if (i in 0 until P.MAX_PROBES) {
                    set(i, m.tipC, m.ambientC, m.battery)
                    askProbe(i + 1)
                }
            }
            is TempSpikeProtocol.Message.AutoReading -> set(m.index, m.tipC, m.ambientC, m.battery)
            is TempSpikeProtocol.Message.ProbeConnection -> if (m.index in 0 until P.MAX_PROBES) {
                seen[m.index] = seen[m.index] || m.connected
                probes[m.index] = if (m.connected) probes[m.index].copy(present = true) else ProbeReading(number = m.index + 1)
                publish()
            }
            is TempSpikeProtocol.Message.ProbeCharging -> if (m.index in 0 until P.MAX_PROBES && m.charging) {
                probes[m.index] = ProbeReading(number = m.index + 1)
                publish()
            }
            TempSpikeProtocol.Message.DeviceOff -> { probes.replaceAll { ProbeReading(number = it.number) }; publish() }
            TempSpikeProtocol.Message.Other -> Unit
        }
    }

    private fun set(i: Int, tip: Double?, amb: Double?, battery: Int) {
        if (i !in 0 until P.MAX_PROBES) return
        val present = tip != null || amb != null
        if (present) seen[i] = true
        probes[i] = ProbeReading(i + 1, tip, amb, present, if (present) battery else null)
        publish()
    }

    private fun publish() {
        // Show every probe that has ever reported, so a probe put back in the dock still has a row.
        onUpdate(probes.filterIndexed { i, _ -> seen[i] })
    }
}
