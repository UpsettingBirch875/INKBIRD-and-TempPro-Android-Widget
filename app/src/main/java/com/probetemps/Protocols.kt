package com.probetemps

import java.util.UUID

/**
 * How the two thermometers report temperatures, worked out from how the official
 * apps read them. The widget only listens and reads; it never writes to a
 * thermometer, so it can't disturb the official app sharing the connection.
 * Pure Kotlin (no Android types) so it can be unit-tested. Temperatures in °C.
 */

/** One probe's latest reading. */
data class ProbeReading(
    val number: Int,              // 1-based probe number
    val tipC: Double? = null,
    val ambientC: Double? = null,
    val present: Boolean = false,
)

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
        /** The thermometer's own regular update for one probe (also seen by Temp Pro). */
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

fun short16(s: String): UUID = UUID.fromString("0000$s-0000-1000-8000-00805f9b34fb")

private fun int16le(d: ByteArray, o: Int): Int =
    ((d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
