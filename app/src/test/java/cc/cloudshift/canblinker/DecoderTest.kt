package cc.cloudshift.canblinker

import cc.cloudshift.canblinker.decoder.bit
import cc.cloudshift.canblinker.decoder.bits2
import cc.cloudshift.canblinker.decoder.u16be
import cc.cloudshift.canblinker.decoder.u16le
import cc.cloudshift.canblinker.decoder.u8
import cc.cloudshift.canblinker.elm.Elm327
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure-JVM tests for the bits that are painful to debug on a moving motorcycle. */
class DecoderTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { (v[it] and 0xFF).toByte() }

    @Test fun parsesSpacedLine() {
        val f = Elm327.parseLine("129 00 11 22 33 44 55 66 77", 1000L)!!
        assertEquals(0x129, f.id)
        assertEquals(8, f.data.size)
        assertEquals(0x77, f.data[7].toInt() and 0xFF)
    }

    @Test fun parsesUnspacedLine() {
        val f = Elm327.parseLine("1200011223344", 1L)!!
        assertEquals(0x120, f.id)
        assertEquals(0x00, f.data[0].toInt() and 0xFF)
        assertEquals(0x44, f.data[4].toInt() and 0xFF)
    }

    @Test fun ignoresNoise() {
        assertNull(Elm327.parseLine("SEARCHING...", 1L))
        assertNull(Elm327.parseLine("NO DATA", 1L))
        assertNull(Elm327.parseLine(">", 1L))
        assertNull(Elm327.parseLine("", 1L))
    }

    @Test fun detectsUnsupportedReply() {
        assert(Elm327.isUnsupported("?"))
        assert(Elm327.isUnsupported("STMA\r?\r"))
        assert(!Elm327.isUnsupported("OK"))
    }

    @Test fun byteHelpers() {
        val b = bytes(0x10, 0x20, 0x30, 0x40)
        assertEquals(0x30.toDouble(), b.u8(2))
        assertEquals(0x2030.toDouble(), b.u16be(1))
        assertEquals(0x3020.toDouble(), b.u16le(1))
        assertNull(b.u8(9))
        assertNull(b.u16be(3))
    }

    @Test fun bitHelpers() {
        // byte 4 = 0b0010_0010: local bit 1 and bit 5 set.
        val b = bytes(0, 0, 0, 0, 0b0010_0010)
        assertEquals(1.0, b.bit(33)) // global 33 = byte 4, local bit 1
        assertEquals(0.0, b.bit(32)) // global 32 = byte 4, local bit 0
        // 2-bit field at global bits 36,37 = byte 4 local bits 4,5.
        // byte 4 = 0b0010_0000: bit4=0, bit5=1 -> value = 0 | (1<<1) = 2.
        val c = bytes(0, 0, 0, 0, 0b0010_0000)
        assertEquals(2.0, c.bits2(36))
    }
}
