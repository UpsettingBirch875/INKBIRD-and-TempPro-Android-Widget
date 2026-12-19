package com.probetemps

import java.util.UUID

/**
 * How the thermometers report temperatures, worked out from how the official
 * apps read them. The widget only listens and reads; it never writes to a
 * thermometer, so it can't disturb the official app sharing the connection.
 * Pure Kotlin (no Android types) so it can be unit-tested. Temperatures in °C.
 */

/** One probe's latest reading. */
data class ProbeReading(
    val number: Int,              // 1-based probe number on its thermometer
    val tipC: Double? = null,
    val ambientC: Double? = null,
    val present: Boolean = false,
    val source: String = "",      // which thermometer (Bluetooth address); blank for the INKBIRD hub
)

/** A probe's alarm: a target (high only) or a range (low and high). °C. */
data class Alarm(val lowC: Double?, val highC: Double) {
    /** Whether this temperature has set the alarm off. */
    fun reached(c: Double): Boolean = c >= highC || (lowC != null && c <= lowC)
}

// ---------------------------------------------------------------------------
// INKBIRD ING14 (INT-14-BW family) hub: service 0xFF00, 4 probe slots
// ---------------------------------------------------------------------------
object Ing14Protocol {
    val SERVICE: UUID = short16("ff00")
    val TEMPS: UUID = short16("ff01")      // 4 bytes per probe slot
    val STATE: UUID = short16("ff03")      // status bit field
    const val PROBES = 4

    fun isNameMatch(name: String?) =
        name != null && (name == "ING14" || name.startsWith("INT-14-BW"))

    private fun isErrorValue(v: Int) = kotlin.math.abs(v) in 32766..32768

    /** FF01: per slot, int16 LE internal temp then int16 LE ambient, in tenths of °C. */
    fun parseTemps(data: ByteArray): List<Pair<Double?, Double?>> {
        val out = mutableListOf<Pair<Double?, Double?>>()
        for (i in 0 until PROBES) {
            val o = i * 4
            if (o + 4 > data.size) break
            val internal = int16le(data, o)
            val ambient = int16le(data, o + 2)
            out += Pair(
                if (isErrorValue(internal)) null else internal / 10.0,
                if (isErrorValue(ambient)) null else ambient / 10.0,
            )
        }
        return out
    }

    /**
     * FF03: 16 status bits per slot, least significant bit first; bit 0 = a probe is
     * paired into this slot and connected. A probe re-paired by the INKBIRD app shows
     * up here, so new probes appear on the widget by themselves.
     */
    fun parseConnected(data: ByteArray): List<Boolean> =
        (0 until PROBES).map { i ->
            val bit = i * 16
            val byteIndex = bit / 8
            byteIndex < data.size && ((data[byteIndex].toInt() shr (bit % 8)) and 1) == 1
        }
}

// ---------------------------------------------------------------------------
// ThermoPro TempSpike (TP963 and family): pushes readings on its own
// ---------------------------------------------------------------------------
object TempSpikeProtocol {
    val SERVICE: UUID = UUID.fromString("93bb7cab-eb14-c5a9-2354-a24f4df9330f")
    val NOTIFY: UUID = short16("ff01")
    const val MAX_PROBES = 4

    private val NAMES = setOf(
        "TP960R", "TP962R", "I61", "TP970R", "TP960W", "I61W", "TP971R", "TP972R",
        "TP963", "TP971S", "TP972S", "TP973R",
    )

    fun isNameMatch(name: String?) = name != null && name in NAMES

    /** uint16 LE, whole °C offset by +30. 0xFFFF, or anything at/below -30, means no reading. */
    fun temp(lo: Byte, hi: Byte): Double? {
        val l = lo.toInt() and 0xFF
        val h = hi.toInt() and 0xFF
        if (l == 0xFF && h == 0xFF) return null
        val c = ((h shl 8) or l) - 30.0
        return if (c <= -30.0 || c >= 300.0) null else c
    }

    sealed class Message {
        /** The thermometer's own regular update for one probe (also seen by TempPro). */
        data class Reading(val index: Int, val tipC: Double?, val ambientC: Double?) : Message()
        data class ProbeConnection(val index: Int, val connected: Boolean) : Message()
        data class ProbeCharging(val index: Int, val charging: Boolean) : Message()
        object DeviceOff : Message()
        object Other : Message()
    }

    fun parse(d: ByteArray): Message {
        if (d.isEmpty()) return Message.Other
        return when (d[0].toInt() and 0xFF) {
            0x10 -> if (d.size >= 8) Message.Reading(d[1].toInt() and 0xFF, temp(d[2], d[3]), temp(d[6], d[7])) else Message.Other
            0x12 -> if (d.size >= 3) Message.ProbeConnection(d[1].toInt() and 0xFF, d[2].toInt() != 0) else Message.Other
            0x17 -> if (d.size >= 3) Message.ProbeCharging(d[1].toInt() and 0xFF, d[2].toInt() == 1) else Message.Other
            0x18 -> Message.DeviceOff
            else -> Message.Other
        }
    }
}

// ---------------------------------------------------------------------------
// ThermoPro TP920 family (TP938, TP25, TP920, TP930 and similar)
// ---------------------------------------------------------------------------
object Tp920Protocol {
    val SERVICE: UUID = UUID.fromString("1086fff0-3343-4817-8bb2-b32206336ce8")
    val NOTIFY: UUID = UUID.fromString("1086fff2-3343-4817-8bb2-b32206336ce8")
    const val MAX_PROBES = 6

    /**
     * One probe value: 2 bytes of packed decimal digits in °C, high byte first.
     * Sign bit, hundreds, tens | units, tenths. FFFF = no probe, DDDD = probe error,
     * EEEE = out of range; all of those (and anything that isn't valid digits) give null.
     */
    fun temp(hiByte: Byte, loByte: Byte): Double? {
        val h = hiByte.toInt() and 0xFF
        val l = loByte.toInt() and 0xFF
        if ((h == 0xFF && l == 0xFF) || (h == 0xDD && l == 0xDD) || (h == 0xEE && l == 0xEE)) return null
        val hundreds = (h and 0x70) shr 4
        val tens = h and 0x0F
        val units = (l and 0xF0) shr 4
        val tenths = l and 0x0F
        if (tens > 9 || units > 9 || tenths > 9) return null
        val v = hundreds * 100 + tens * 10 + units + tenths / 10.0
        val c = if (h and 0x80 != 0) -v else v
        return if (c < -40.0 || c > 400.0) null else c
    }

    /**
     * The thermometer's regular temperature update: [0x30][length][battery][unit][alarms]
     * then 2 bytes per probe slot, then a checksum. An older form, 0x25, has the probe
     * slots one byte earlier. Returns one entry per slot (null = no reading), or null if
     * this isn't a temperature update.
     */
    fun parseTemps(d: ByteArray): List<Double?>? {
        if (d.size < 2) return null
        val start = when (d[0].toInt() and 0xFF) {
            0x30 -> 5
            0x25 -> 4
            else -> return null
        }
        val declared = (d[1].toInt() and 0xFF) + 2       // type + length + payload, before the checksum
        val end = if (declared in (start + 2)..d.size) declared else d.size - 1
        val out = mutableListOf<Double?>()
        var o = start
        while (o + 1 < end && out.size < MAX_PROBES) {
            out += temp(d[o], d[o + 1])
            o += 2
        }
        return out
    }

    /** An alarm setting for one probe, as the thermometer reports it; alarm null = no alarm. */
    data class AlarmReport(val probeNumber: Int?, val probeIndex: Int?, val alarm: Alarm?)

    private fun alarm(type: Int, hiHi: Byte, hiLo: Byte, loHi: Byte, loLo: Byte): Alarm? {
        if (type == 0) return null
        val high = temp(hiHi, hiLo) ?: return null
        val low = if (type >= 128) temp(loHi, loLo) else null
        return Alarm(low, high)
    }

    /**
     * Alarm settings, when the thermometer reports them:
     *  - 0x23 / 0x24: [code][len][probe number][type][high 2][low 2] for one probe.
     *    Type 0 = no alarm, below 128 = target only, 128 and up = low to high range.
     *  - 0x32: the same type/high/low for the first two probes, sent by the thermometer
     *    when its own buttons change a setting.
     */
    fun parseAlarms(d: ByteArray): List<AlarmReport>? {
        if (d.size < 2) return null
        fun u(i: Int) = d[i].toInt() and 0xFF
        return when (u(0)) {
            0x23, 0x24 -> if (d.size >= 8) listOf(AlarmReport(u(2), null, alarm(u(3), d[4], d[5], d[6], d[7]))) else null
            0x32 -> if (d.size >= 12) listOf(
                AlarmReport(null, 0, alarm(u(2), d[3], d[4], d[5], d[6])),
                AlarmReport(null, 1, alarm(u(7), d[8], d[9], d[10], d[11])),
            ) else null
            else -> null
        }
    }
}

fun short16(s: String): UUID = UUID.fromString("0000$s-0000-1000-8000-00805f9b34fb")

private fun int16le(d: ByteArray, o: Int): Int =
    ((d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
