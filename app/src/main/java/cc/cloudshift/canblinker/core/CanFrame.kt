package cc.cloudshift.canblinker.core

/**
 * One CAN frame as received from the ELM327 in monitor mode.
 *
 * @param id    11-bit (or 29-bit) arbitration ID, e.g. 0x129.
 * @param data  payload bytes (0..8), order as on the wire.
 * @param epochMillis capture time, used by the session logger.
 * @param raw   the original line from the dongle, kept verbatim for the log file.
 */
data class CanFrame(
    val id: Int,
    val data: ByteArray,
    val epochMillis: Long,
    val raw: String,
) {
    /** Hex view used in the on-screen log, e.g. "129  8  00 11 22 ...". */
    fun toLogLine(): String {
        val sb = StringBuilder()
        sb.append(idHex()).append("  ").append(data.size).append("  ")
        for (b in data) {
            sb.append(HEX[(b.toInt() ushr 4) and 0xF])
            sb.append(HEX[b.toInt() and 0xF])
            sb.append(' ')
        }
        return sb.toString().trimEnd()
    }

    fun idHex(): String = id.toString(16).uppercase().padStart(3, '0')

    // data class with a ByteArray needs explicit equals/hashCode.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CanFrame) return false
        return id == other.id && epochMillis == other.epochMillis && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + data.contentHashCode()
        result = 31 * result + epochMillis.hashCode()
        return result
    }

    companion object {
        private val HEX = "0123456789ABCDEF".toCharArray()
    }
}
