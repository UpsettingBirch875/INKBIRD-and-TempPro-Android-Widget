package com.probetemps

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.content.Context
import java.util.UUID

/**
 * An INKBIRD thermometer or hub (ING14 and the other models in [InkbirdProtocol]), on
 * the connection the INKBIRD app opened. The INKBIRD app has already done the device's
 * security check on that connection. This listens for the temps (and, on the ING14, the
 * slot status) the device sends by itself; it reads them once on joining, and again
 * only if the device stops sending (every 30 seconds at most, less often than the
 * INKBIRD app's own reads). A read's answer goes only to this client. Nothing is written.
 */
class InkbirdClient(
    context: Context,
    device: BluetoothDevice,
    val model: InkbirdProtocol.Model,
    private val onUpdate: (List<ProbeReading>) -> Unit,
    onDisconnected: (GattClient) -> Unit,
    onWrongDevice: (GattClient) -> Unit,
) : GattClient(context, device, onDisconnected, onWrongDevice) {

    override val tag = "INKBIRD ${model.label}"
    override fun matches(g: BluetoothGatt) = g.getService(P.SERVICE)?.getCharacteristic(P.TEMPS) != null
    private val P = InkbirdProtocol
    private var temps: List<Double?> = emptyList()
    private var connected: List<Boolean>? = null

    private fun readAll() {
        char(P.SERVICE, P.TEMPS)?.let { read(it) }
        if (model.slotState) char(P.SERVICE, P.STATE)?.let { read(it) }
    }

    /** Only if the device has stopped sending temps by itself; normally nothing is read. */
    private val fallback = object : Runnable {
        override fun run() {
            if (!notifiedWithin(P.TEMPS, 25_000)) readAll()
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onReady(g: BluetoothGatt) {
        char(P.SERVICE, P.TEMPS)?.let { listen(it) }
        if (model.slotState) char(P.SERVICE, P.STATE)?.let { listen(it) }
        readAll() // once, so the widget has temps straight away
        handler.postDelayed(fallback, 30_000)
    }

    override fun onValue(uuid: UUID, value: ByteArray) {
        when (uuid) {
            P.TEMPS -> { temps = P.parseTemps(model, value); publish() }
            P.STATE -> if (model.slotState) { connected = P.parseConnected(value, model.probes); publish() }
        }
    }

    /** Every probe slot the model has, so the widget keeps them in place. */
    private fun publish() {
        onUpdate((0 until model.probes).map { i ->
            val t = temps.getOrNull(i)
            ProbeReading(i + 1, t, null, present = connected?.getOrNull(i) ?: (t != null), source = device.address)
        })
    }
}

/**
 * Any ThermoPro thermometer, on the connection the TempPro app opened. Which data
 * format it uses is decided by its Bluetooth service, not its name, so new models of
 * either family work without changes:
 *  - TempSpike family (TP963, TP962, TP970...): pushes each probe's reading itself.
 *  - TP920 family (TP938, TP25, TP920, TP930...): pushes all probes every few seconds;
 *    TempPro acknowledges each update itself.
 * This only listens: it never reads or writes, so the TempPro app's traffic with the
 * thermometer is exactly what it would be without the widget.
 */
class ThermoProClient(
    context: Context,
    device: BluetoothDevice,
    private val onUpdate: (List<ProbeReading>) -> Unit,
    /** An alarm setting the thermometer reported for one of its probes (null = alarm off). */
    private val onAlarm: (probeNumber: Int, alarm: Alarm?) -> Unit,
    onDisconnected: (GattClient) -> Unit,
    onWrongDevice: (GattClient) -> Unit,
) : GattClient(context, device, onDisconnected, onWrongDevice) {

    override var tag = "ThermoPro"
    private enum class Family { TEMPSPIKE, TP920 }
    private var family = Family.TEMPSPIKE
    private val probes = MutableList(MAX) { ProbeReading(it + 1) }
    private val seen = BooleanArray(MAX)
    /** How many probe slots this thermometer has, as far as its messages show. */
    var slotCount = 0
        private set

    override fun matches(g: BluetoothGatt): Boolean = when {
        g.getService(TempSpikeProtocol.SERVICE) != null -> { family = Family.TEMPSPIKE; tag = "TempSpike family"; true }
        g.getService(Tp920Protocol.SERVICE) != null -> { family = Family.TP920; tag = "TP920 family"; true }
        else -> false
    }

    private fun notifyChar() = when (family) {
        Family.TEMPSPIKE -> char(TempSpikeProtocol.SERVICE, TempSpikeProtocol.NOTIFY)
        Family.TP920 -> char(Tp920Protocol.SERVICE, Tp920Protocol.NOTIFY)
    }

    override fun onReady(g: BluetoothGatt) {
        notifyChar()?.let { listen(it) }
    }

    override fun onValue(uuid: UUID, value: ByteArray) {
        when (family) {
            Family.TEMPSPIKE -> if (uuid == TempSpikeProtocol.NOTIFY) tempSpike(value)
            Family.TP920 -> if (uuid == Tp920Protocol.NOTIFY) tp920(value)
        }
    }

    private fun tp920(value: ByteArray) {
        Tp920Protocol.parseAlarms(value)?.let { reports ->
            val inUse = seen.indices.filter { seen[it] }
            reports.forEach { r ->
                // 0x32 counts probes in use (first, second); 0x23/0x24 name the probe slot.
                val n = r.probeNumber ?: inUse.getOrNull(r.probeIndex ?: -1)?.plus(1) ?: ((r.probeIndex ?: 0) + 1)
                if (n in 1..MAX) onAlarm(n, r.alarm)
            }
            return
        }
        val slots = Tp920Protocol.parseTemps(value) ?: return
        slotCount = maxOf(slotCount, slots.size.coerceAtMost(MAX))
        slots.forEachIndexed { i, c ->
            if (i >= MAX) return@forEachIndexed
            if (c != null) seen[i] = true
            probes[i] = ProbeReading(i + 1, c, null, present = c != null)
        }
        publish()
    }

    private fun tempSpike(value: ByteArray) {
        when (val m = TempSpikeProtocol.parse(value)) {
            is TempSpikeProtocol.Message.Reading -> if (m.index in 0 until MAX) {
                slotCount = maxOf(slotCount, m.index + 1)
                val present = m.tipC != null
                if (present) seen[m.index] = true
                probes[m.index] = ProbeReading(m.index + 1, m.tipC, m.ambientC, present)
                publish()
            }
            is TempSpikeProtocol.Message.ProbeConnection -> if (m.index in 0 until MAX) {
                if (m.connected) seen[m.index] = true
                probes[m.index] = if (m.connected) probes[m.index].copy(present = true) else ProbeReading(m.index + 1)
                publish()
            }
            is TempSpikeProtocol.Message.ProbeCharging -> if (m.index in 0 until MAX && m.charging) {
                probes[m.index] = ProbeReading(m.index + 1)
                publish()
            }
            TempSpikeProtocol.Message.DeviceOff -> { probes.replaceAll { ProbeReading(it.number) }; publish() }
            TempSpikeProtocol.Message.Other -> Unit
        }
    }

    private fun publish() = onUpdate(probes.filterIndexed { i, _ -> seen[i] }.map { it.copy(source = device.address) })

    companion object {
        const val MAX = 6

        /** Names ThermoPro thermometers use. Only a guide: the Bluetooth service decides. */
        fun isNameMatch(name: String?) = name != null &&
            (name.startsWith("TP") || TempSpikeProtocol.isNameMatch(name) ||
                name in setOf("Thermopro", "P900", "SmartBBQ", "I61", "I61W"))
    }
}
