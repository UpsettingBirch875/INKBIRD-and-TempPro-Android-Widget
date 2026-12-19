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

    @Test
    fun tp920Digits() {
        assertEquals(63.5, Tp920Protocol.temp(0x06.toByte(), 0x35.toByte())!!, 0.001)
        assertEquals(104.2, Tp920Protocol.temp(0x10.toByte(), 0x42.toByte())!!, 0.001)
        assertEquals(-5.5, Tp920Protocol.temp(0x80.toByte(), 0x55.toByte())!!, 0.001)
        assertNull(Tp920Protocol.temp(0xFF.toByte(), 0xFF.toByte()))   // no probe
        assertNull(Tp920Protocol.temp(0xDD.toByte(), 0xDD.toByte()))   // probe error
        assertNull(Tp920Protocol.temp(0xEE.toByte(), 0xEE.toByte()))   // out of range
        assertNull(Tp920Protocol.temp(0x0A.toByte(), 0x00.toByte()))   // not valid digits
    }

    @Test
    fun tp920Update() {
        // 0x30, length 11: battery, unit (°C), alarms, 4 slots, checksum
        val d = bytes("300b" + "640c00" + "0635" + "ffff" + "1042" + "ffff" + "aa")
        val t = Tp920Protocol.parseTemps(d)!!
        assertEquals(4, t.size)
        assertEquals(63.5, t[0]!!, 0.001)
        assertNull(t[1])
        assertEquals(104.2, t[2]!!, 0.001)
        assertNull(t[3])
        // the older 0x25 form starts one byte earlier
        val old = Tp920Protocol.parseTemps(bytes("2506" + "0000" + "0635" + "ffff" + "aa"))!!
        assertEquals(63.5, old[0]!!, 0.001)
        // anything else isn't a temperature update
        assertNull(Tp920Protocol.parseTemps(bytes("0103010a00")))
    }

    @Test
    fun tp920Alarms() {
        // 0x23/0x24: probe 1, target only (type 10), 93.3°C
        val one = Tp920Protocol.parseAlarms(bytes("2406" + "01" + "0a" + "0933" + "0000" + "aa"))!!.single()
        assertEquals(1, one.probeNumber)
        assertEquals(93.3, one.alarm!!.highC, 0.001)
        assertNull(one.alarm!!.lowC)
        // range (type 130): high 121.1, low 107.2
        val range = Tp920Protocol.parseAlarms(bytes("2306" + "02" + "82" + "1211" + "1072" + "aa"))!!.single()
        assertEquals(2, range.probeNumber)
        assertEquals(107.2, range.alarm!!.lowC!!, 0.001)
        assertEquals(121.1, range.alarm!!.highC, 0.001)
        // type 0: alarm off
        assertNull(Tp920Protocol.parseAlarms(bytes("2406" + "01" + "00" + "ffff" + "ffff" + "aa"))!!.single().alarm)
        // 0x32: first two probes
        val two = Tp920Protocol.parseAlarms(bytes("320a" + "0a" + "0933" + "0000" + "00" + "ffff" + "ffff" + "aa"))!!
        assertEquals(0, two[0].probeIndex)
        assertEquals(93.3, two[0].alarm!!.highC, 0.001)
        assertNull(two[1].alarm)
        // a temperature update isn't an alarm setting
        assertNull(Tp920Protocol.parseAlarms(bytes("300b" + "640c00" + "0635" + "ffff" + "aa")))
    }

    @Test
    fun alarmReached() {
        assertTrue(Alarm(null, 93.0).reached(93.0))
        assertTrue(!Alarm(null, 93.0).reached(92.9))
        assertTrue(Alarm(100.0, 120.0).reached(99.0))
        assertTrue(!Alarm(100.0, 120.0).reached(110.0))
    }
}
