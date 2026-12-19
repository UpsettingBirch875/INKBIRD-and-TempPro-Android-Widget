package com.probetemps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolsTest {

    private fun bytes(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun ing14Temps() {
        // slot 1: 63.5°C internal, 107.0°C ambient; slots 2-4: error values (no probe)
        val d = bytes("7b022e04" + "fe7ffe7f" + "ff7fff7f" + "00800080" + "f000")
        val t = Ing14Protocol.parseTemps(d)
        assertEquals(63.5, t[0].first!!, 0.001)
        assertEquals(107.0, t[0].second!!, 0.001)
        assertNull(t[1].first)
        assertNull(t[2].first)
        assertNull(t[3].second)
    }

    @Test
    fun ing14Connected() {
        // slots 1 and 3 have a probe
        val d = bytes("0100" + "0000" + "0100" + "0000" + "00")
        assertEquals(listOf(true, false, true, false), Ing14Protocol.parseConnected(d))
    }

    @Test
    fun ing14Names() {
        assertTrue(Ing14Protocol.isNameMatch("ING14"))
        assertTrue(Ing14Protocol.isNameMatch("INT-14-BW_WH"))
        assertEquals(false, Ing14Protocol.isNameMatch("ING14S")) // different hardware, different format
    }

    @Test
    fun tempSpikeReading() {
        // probe 2 (index 1): tip 0x005F-30 = 65°C, ambient 0x0082-30 = 100°C
        val m = TempSpikeProtocol.parse(bytes("10015f00c4098200"))
        m as TempSpikeProtocol.Message.Reading
        assertEquals(1, m.index)
        assertEquals(65.0, m.tipC!!, 0.001)
        assertEquals(100.0, m.ambientC!!, 0.001)
    }

    @Test
    fun tempSpikeNoReading() {
        val m = TempSpikeProtocol.parse(bytes("1000ffffc409ffff"))
        m as TempSpikeProtocol.Message.Reading
        assertNull(m.tipC)
        assertNull(m.ambientC)
    }
}
