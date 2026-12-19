package com.probetemps

import java.util.UUID

/**
 * Byte formats for the two thermometers, worked out from how the official apps
 * talk to them. Pure Kotlin (no Android types) so it can be unit-tested.
 * All temperatures here are in degrees Celsius.
 */

object Crc8 {
    /** Non-reflected CRC-8 with the given polynomial and initial value. */
    fun calc(data: ByteArray, poly: Int, init: Int): Int {
        var crc = init and 0xFF
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 0x80 != 0) ((crc shl 1) xor poly) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    fun dvbS2(data: ByteArray) = calc(data, 0xD5, 0x00)
    fun cdma2000(data: ByteArray) = calc(data, 0x9B, 0xFF)
}

/** One probe's latest reading. */
data class ProbeReading(
    val number: Int = 0,          // 1-based probe number
    val tipC: Double? = null,
    val ambientC: Double? = null,
    val present: Boolean = false,
    val battery: Int? = null,
)

// ---------------------------------------------------------------------------
// INKBIRD ING14 (INT-14-BW family): service 0xFF00
// ---------------------------------------------------------------------------
object Ing14Protocol {
    val SERVICE: UUID = short16("ff00")
    val TEMPS: UUID = short16("ff01")      // read: 4 bytes per probe
    val COMMAND: UUID = short16("ff02")    // write commands, replies come back here
    val STATE: UUID = short16("ff03")      // read: status bit field
    val BATTERY: UUID = short16("2a19")    // read: base battery, then each probe
    val NOTIFY_CHARS = listOf("ff01", "ff02", "ff03", "ff04", "ff05", "ff06", "2a19").map { short16(it) }

    const val PROBES = 4

    /** First step of the handshake: ask the base for a challenge. */
    val REQUEST_CHALLENGE = byteArrayOf(0x01, 0xFB.toByte())

    fun isNameMatch(name: String?) =
        name != null && (name == "ING14" || name.startsWith("INT-14-BW"))

    /**
     * The base replies on FF02 with [length][0xFB][challenge...].
     * Returns the challenge bytes, or null if this isn't a challenge reply.
     */
    fun challengeFrom(reply: ByteArray): ByteArray? =
        if (reply.size >= 2 && (reply[1].toInt() and 0xFF) == 0xFB) reply.copyOfRange(2, reply.size) else null

    /** True when FF02 says the handshake was accepted: [length][0xFC]... */
    fun isVerified(reply: ByteArray) = reply.size >= 2 && (reply[1].toInt() and 0xFF) == 0xFC

    /**
     * Builds the handshake answer: [length][0xFC][7-byte code].
     * The code is the current time (milliseconds part, then seconds, both
     * little-endian) plus two CRC-8 checks, one of which covers the challenge.
     */
    fun verifyReply(challenge: ByteArray, nowMillis: Long): ByteArray {
        val seconds = nowMillis / 1000
        val millis = (nowMillis % 1000).toInt()
        val head = byteArrayOf(
            (millis and 0xFF).toByte(),
            ((millis shr 8) and 0xFF).toByte(),
            (seconds and 0xFF).toByte(),
            ((seconds shr 8) and 0xFF).toByte(),
            ((seconds shr 16) and 0xFF).toByte(),
            ((seconds shr 24) and 0xFF).toByte(),
        )
        val withChecks = head + byteArrayOf(
            Crc8.dvbS2(head).toByte(),
            Crc8.cdma2000(challenge).toByte(),
        )
        val code = head + byteArrayOf(Crc8.dvbS2(withChecks).toByte())
        val body = byteArrayOf(0xFC.toByte()) + code
        return byteArrayOf(body.size.toByte()) + body
    }

    private fun isErrorValue(v: Int) = kotlin.math.abs(v) in 32766..32768

    /** FF01: for each probe, int16 LE internal temp then int16 LE ambient, tenths of °C. */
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

    /** FF03: 16 status bits per probe, least significant bit first; bit 0 = probe connected. */
    fun parseConnected(data: ByteArray): List<Boolean> =
        (0 until PROBES).map { i ->
            val bit = i * 16
            val byteIndex = bit / 8
            byteIndex < data.size && ((data[byteIndex].toInt() shr (bit % 8)) and 1) == 1
        }

    /** 2A19: [base %][probe 1 %][probe 2 %]...; 0x7F means unknown. */
    fun parseProbeBatteries(data: ByteArray): List<Int?> =
        (0 until PROBES).map { i ->
            val idx = i + 1
            if (idx >= data.size) null
            else (data[idx].toInt() and 0xFF).let { if (it == 0x7F) null else minOf(it, 100) }
        }
}

// ---------------------------------------------------------------------------
// ThermoPro TempSpike (TP963 and family)
// ---------------------------------------------------------------------------
object TempSpikeProtocol {
    val SERVICE: UUID = UUID.fromString("93bb7cab-eb14-c5a9-2354-a24f4df9330f")
    val NOTIFY: UUID = short16("ff01")
    val WRITE: UUID = short16("ff02")

    const val MAX_PROBES = 4

    private val NAMES = setOf(
        "TP960R", "TP962R", "I61", "TP970R", "TP960W", "I61W", "TP971R", "TP972R",
        "TP963", "TP971S", "TP972S", "TP973R",
    )

    fun isNameMatch(name: String?) = name != null && name in NAMES

    fun readProbe(index: Int) = byteArrayOf(0x01, index.toByte())

    /** Temps are uint16 LE, whole °C offset by +30. 0xFFFF or anything at/below -30 means none. */
    fun temp(lo: Byte, hi: Byte): Double? {
        val l = lo.toInt() and 0xFF
        val h = hi.toInt() and 0xFF
        if (l == 0xFF && h == 0xFF) return null
        val c = ((h shl 8) or l) - 30.0
        return if (c <= -30.0 || c >= 300.0) null else c
    }

    /** Probe battery from its reported voltage (millivolts). */
    fun battery(lo: Byte, hi: Byte): Int {
        val mv = ((hi.toInt() and 0xFF) shl 8) or (lo.toInt() and 0xFF)
        return when {
            mv < 2311 -> 0
            mv < 2451 -> 33
            mv < 2601 -> 66
            else -> 100
        }
    }

    sealed class Message {
        /** Reply to readProbe(); the index is the one we asked for. */
        data class Reading(val tipC: Double?, val ambientC: Double?, val battery: Int) : Message()
        /** Pushed by the device on its own, with the probe index. */
        data class AutoReading(val index: Int, val tipC: Double?, val ambientC: Double?, val battery: Int) : Message()
        data class ProbeConnection(val index: Int, val connected: Boolean) : Message()
        data class ProbeCharging(val index: Int, val charging: Boolean) : Message()
        object DeviceOff : Message()
        object Other : Message()
    }

    fun parse(d: ByteArray): Message {
        if (d.isEmpty()) return Message.Other
        return when (d[0].toInt() and 0xFF) {
            0x01 -> if (d.size >= 7) Message.Reading(temp(d[1], d[2]), temp(d[5], d[6]), battery(d[3], d[4])) else Message.Other
            0x10 -> if (d.size >= 8) Message.AutoReading(d[1].toInt() and 0xFF, temp(d[2], d[3]), temp(d[6], d[7]), battery(d[4], d[5])) else Message.Other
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
