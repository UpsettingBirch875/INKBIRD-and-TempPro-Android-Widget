package com.probetemps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ProtocolsTest {

    @Test
    fun crcCheckValues() {
        val check = "123456789".toByteArray()
        assertEquals(0xBC, Crc8.dvbS2(check))
        assertEquals(0xDA, Crc8.cdma2000(check))
    }

    // --- A literal, string-based port of the INKBIRD app's handshake code, quirks included ---
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    private fun bytes(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun addZero(s: String, n: Int): String = if (s.length < n) addZero("0$s", n) else s
    private fun intToHex2(v: Int, n: Int): String = Integer.toHexString(v).let { if (it.length >= n) it else "0".repeat(n - it.length) + it }
    private fun strToLen(s: String, n: Int) = if (s.length >= n) s else s + "0".repeat(n - s.length)
    private fun intToHex(v0: Int, n: Int): String {
        val chars = "0123456789ABCDEF"; var v = v0; val sb = StringBuilder()
        while (v != 0) { sb.append(chars[v % 16]); v /= 16 }
        return addZero(sb.reverse().toString(), n)
    }
    private fun crcStr(v: Int) = strToLen(intToHex(v, 2), 2)
    private fun intToLen(v: Int, n: Int) = if (v.toString().length < n) addZero("0$v", n) else v.toString()

    private fun referenceReply(challengeHex: String, millisStr: String): String {
        val hb = bytes(challengeHex)
        val h2 = bytes(strToLen(intToHex2(millisStr.substring(0, 10).toInt(), 8), 8))
        val h3 = bytes(strToLen(intToHex2(millisStr.substring(10, 13).toInt(), 4), 4))
        val arr = byteArrayOf(h3[1], h3[0], h2[3], h2[2], h2[1], h2[0],
            bytes(crcStr(Crc8.dvbS2(byteArrayOf(h3[1], h3[0], h2[3], h2[2], h2[1], h2[0]))))[0],
            bytes(crcStr(Crc8.cdma2000(hb)))[0])
        val b8 = bytes(crcStr(Crc8.dvbS2(arr)))[0]
        val code = hex(byteArrayOf(arr[0], arr[1], arr[2], arr[3], arr[4], arr[5], b8))
        val str = "fc$code"
        return intToLen(str.length / 2, 2) + str
    }

    @Test
    fun ing14HandshakeMatchesOfficialLogic() {
        val rnd = Random(42)
        repeat(2000) {
            val now = 1_700_000_000_000L + rnd.nextLong(0, 300_000_000_000L)
            val challenge = ByteArray(rnd.nextInt(4, 12)) { rnd.nextInt(256).toByte() }
            val mine = Ing14Protocol.verifyReply(challenge, now)
            val ref = referenceReply(hex(challenge), now.toString())
            assertEquals(ref, hex(mine))
        }
    }

    @Test
    fun ing14Challenge() {
        val reply = bytes("05fb0a0b0c0d")
        assertArrayEquals(bytes("0a0b0c0d"), Ing14Protocol.challengeFrom(reply))
        assertTrue(Ing14Protocol.isVerified(bytes("02fc00")))
    }

    @Test
    fun ing14Temps() {
        // probe 1: 63.5°C internal, 107.0°C ambient; probe 2: no reading
        val d = bytes("7b022e04" + "fe7ffe7f" + "ff7fff7f" + "00800080" + "f000")
        val t = Ing14Protocol.parseTemps(d)
        assertEquals(63.5, t[0].first!!, 0.001)
        assertEquals(107.0, t[0].second!!, 0.001)
        assertNull(t[1].first)
        assertNull(t[3].second)
    }

    @Test
    fun ing14Connected() {
        // probe 1 bit 0 set, probe 3 bit 0 set
        val d = bytes("0100" + "0000" + "0100" + "0000" + "00")
        assertEquals(listOf(true, false, true, false), Ing14Protocol.parseConnected(d))
    }

    @Test
    fun tempSpikeParse() {
        // auto reading for probe 1: tip 0x005F-30 = 65°C, battery 2500mV, ambient 0x0082-30 = 100°C
        val m = TempSpikeProtocol.parse(bytes("10015f00c4098200"))
        m as TempSpikeProtocol.Message.AutoReading
        assertEquals(1, m.index)
        assertEquals(65.0, m.tipC!!, 0.001)
        assertEquals(100.0, m.ambientC!!, 0.001)
        assertEquals(66, m.battery)

        val r = TempSpikeProtocol.parse(bytes("01ffff2c0affff"))
        r as TempSpikeProtocol.Message.Reading
        assertNull(r.tipC)
        assertEquals(100, r.battery)
    }
}
