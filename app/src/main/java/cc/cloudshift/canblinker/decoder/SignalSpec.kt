package cc.cloudshift.canblinker.decoder

import cc.cloudshift.canblinker.core.CanFrame

/**
 * One decode rule: "when a frame with [frameId] arrives, run [decode] over its
 * payload to produce the value for output signal [name]".
 *
 * A single CAN frame can feed several signals — just add several specs with the
 * same frameId. Adding a brand-new signal is one line in [SignalTable].
 *
 * [decode] returns null to mean "this frame didn't carry a usable value" (e.g.
 * payload too short), in which case the previous value is left untouched.
 */
data class SignalSpec(
    val name: String,
    val frameId: Int,
    val decode: (ByteArray) -> Double?,
)

/* ---------- tiny byte helpers so each spec stays a readable one-liner ---------- */

/** Unsigned byte at [i], or null if out of range. */
fun ByteArray.u8(i: Int): Double? = if (i in indices) (this[i].toInt() and 0xFF).toDouble() else null

/** Unsigned 16-bit big-endian starting at [i] (i = high byte). */
fun ByteArray.u16be(i: Int): Double? =
    if (i + 1 in indices) (((this[i].toInt() and 0xFF) shl 8) or (this[i + 1].toInt() and 0xFF)).toDouble() else null

/** Unsigned 16-bit little-endian starting at [i] (i = low byte). */
fun ByteArray.u16le(i: Int): Double? =
    if (i + 1 in indices) (((this[i + 1].toInt() and 0xFF) shl 8) or (this[i].toInt() and 0xFF)).toDouble() else null

/**
 * Single bit, counting bit 0 = LSB of byte 0, bit 8 = LSB of byte 1, etc.
 * Returns 1.0 / 0.0, or null if the byte isn't present. Matches the
 * "0x450 bit 33 = ABS state" style of the community CAN notes.
 */
fun ByteArray.bit(globalBit: Int): Double? {
    val byteIndex = globalBit / 8
    val bitInByte = globalBit % 8
    if (byteIndex !in indices) return null
    return ((this[byteIndex].toInt() ushr bitInByte) and 0x1).toDouble()
}

/** Two-bit field [hiBit..hiBit-1]? No — [lowBit, lowBit+1] read as a 0..3 number. */
fun ByteArray.bits2(lowGlobalBit: Int): Double? {
    val a = bit(lowGlobalBit) ?: return null
    val b = bit(lowGlobalBit + 1) ?: return null
    return (a.toInt() or (b.toInt() shl 1)).toDouble()
}
