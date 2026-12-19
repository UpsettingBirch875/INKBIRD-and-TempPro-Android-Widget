package com.probetemps

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.content.Context
import java.util.UUID

/**
 * INKBIRD ING14, on the connection the INKBIRD app opened. The INKBIRD app has
 * already done the hub's security check on that connection, so this only reads
 * the temps and slot status (same 10-second rhythm as the INKBIRD app) and listens
 * for the values the hub pushes. Reads go only to this client and don't affect the app.
 */
class Ing14Client(
    context: Context,
    device: BluetoothDevice,
    private val onUpdate: (List<ProbeReading>) -> Unit,
    onDisconnected: (GattClient) -> Unit,
) : GattClient(context, device, onDisconnected) {

    override val tag = "ING14"
    private val P = Ing14Protocol
    private var temps: List<Pair<Double?, Double?>> = emptyList()
    private var connected: List<Boolean>? = null

    private val poll = object : Runnable {
        override fun run() {
            char(P.SERVICE, P.TEMPS)?.let { read(it) }
            char(P.SERVICE, P.STATE)?.let { read(it) }
            handler.postDelayed(this, 10_000)
        }
    }

    override fun onReady(g: BluetoothGatt) {
        char(P.SERVICE, P.TEMPS)?.let { listen(it) }
        char(P.SERVICE, P.STATE)?.let { listen(it) }
        handler.post(poll)
    }

    override fun onValue(uuid: UUID, value: ByteArray) {
        when (uuid) {
            P.TEMPS -> { temps = P.parseTemps(value); publish() }
            P.STATE -> { connected = P.parseConnected(value); publish() }
        }
    }

    private fun publish() {
        onUpdate((0 until P.PROBES).map { i ->
            val t = temps.getOrNull(i)
            val hasTemp = t?.first != null || t?.second != null
            ProbeReading(i + 1, t?.first, t?.second, present = connected?.getOrNull(i) ?: hasTemp)
        })
    }
}

/**
 * ThermoPro TempSpike, on the connection the Temp Pro app opened. The thermometer
 * pushes each probe's readings by itself; this only listens and never sends a request,
 * so Temp Pro never sees a reply it didn't ask for.
 */
class TempSpikeClient(
    context: Context,
    device: BluetoothDevice,
    private val onUpdate: (List<ProbeReading>) -> Unit,
    onDisconnected: (GattClient) -> Unit,
) : GattClient(context, device, onDisconnected) {

    override val tag = "TempSpike"
    private val P = TempSpikeProtocol
    private val probes = MutableList(P.MAX_PROBES) { ProbeReading(it + 1) }
    private val seen = BooleanArray(P.MAX_PROBES)

    override fun onReady(g: BluetoothGatt) {
        char(P.SERVICE, P.NOTIFY)?.let { listen(it) }
    }

    override fun onValue(uuid: UUID, value: ByteArray) {
        if (uuid != P.NOTIFY) return
        when (val m = P.parse(value)) {
            is TempSpikeProtocol.Message.Reading -> if (m.index in 0 until P.MAX_PROBES) {
                val present = m.tipC != null || m.ambientC != null
                if (present) seen[m.index] = true
                probes[m.index] = ProbeReading(m.index + 1, m.tipC, m.ambientC, present)
                publish()
            }
            is TempSpikeProtocol.Message.ProbeConnection -> if (m.index in 0 until P.MAX_PROBES) {
                if (m.connected) seen[m.index] = true
                probes[m.index] = if (m.connected) probes[m.index].copy(present = true) else ProbeReading(m.index + 1)
                publish()
            }
            is TempSpikeProtocol.Message.ProbeCharging -> if (m.index in 0 until P.MAX_PROBES && m.charging) {
                probes[m.index] = ProbeReading(m.index + 1)
                publish()
            }
            TempSpikeProtocol.Message.DeviceOff -> { probes.replaceAll { ProbeReading(it.number) }; publish() }
            TempSpikeProtocol.Message.Other -> Unit
        }
    }

    private fun publish() = onUpdate(probes.filterIndexed { i, _ -> seen[i] })
}
