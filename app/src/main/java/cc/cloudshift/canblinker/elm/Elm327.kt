package cc.cloudshift.canblinker.elm

import cc.cloudshift.canblinker.core.CanFrame

/**
 * Pure (no-IO) helpers for the ELM327 / STN protocol: the init command list,
 * the monitor-mode selection, and parsing a streamed line into a [CanFrame].
 *
 * Kept IO-free so it is trivially unit-testable. The actual socket read/write
 * lives in BluetoothCanClient.
 */
object Elm327 {

    /** Commands are terminated with a carriage return. */
    const val CR = '\r'

    /**
     * Init sequence run once after connect, in order. Each expects an "OK"-ish
     * reply terminated by the '>' prompt.
     *
     *  ATZ   - reset (gives the chip a clean slate; slowest command, ~1s)
     *  ATE0  - echo off (so our commands aren't echoed back into the stream)
     *  ATL0  - linefeeds off (lines terminated by CR only)
     *  ATH1  - headers ON: we *need* the CAN ID on every monitored frame
     *  ATSP6 - protocol 6 = ISO 15765-4 CAN, 11-bit ID, 500 kbaud (KTM powertrain bus)
     *
     * We intentionally leave spaces ON (no ATS0): spaced output parses reliably
     * across clone firmwares and makes the capture files easy to diff by eye.
     */
    val INIT_COMMANDS = listOf("ATZ", "ATE0", "ATL0", "ATH1", "ATSP6")

    /** Preferred monitor command (STN chips: faster, more reliable framing). */
    const val MONITOR_PRIMARY = "STMA"

    /** Fallback for genuine ELM327 clones that don't speak ST commands. */
    const val MONITOR_FALLBACK = "ATMA"

    /** A reply containing any of these means "I don't understand that command". */
    private val UNSUPPORTED_MARKERS = listOf("?", "UNABLE", "ERROR")

    /** Lines that are protocol chatter, not CAN frames. */
    private val NOISE = listOf(
        "SEARCHING", "STOPPED", "NO DATA", "BUFFER FULL", "CAN ERROR",
        "OK", "ELM327", "STN", "?",
    )

    fun isUnsupported(reply: String): Boolean {
        val up = reply.uppercase()
        return UNSUPPORTED_MARKERS.any { up.contains(it) }
    }

    /**
     * Parse one streamed monitor line into a frame, or null if it is noise.
     *
     * Handles both common dongle formats:
     *   spaced:    "129 00 11 22 33 44 55 66 77"
     *   unspaced:  "12900112233445566 77"  ->  "1290011223344556677"
     *
     * Assumes 11-bit IDs (3 hex digits) because we forced ATSP6. If you ever
     * monitor a 29-bit bus, extend this to detect 8-hex-digit IDs.
     */
    fun parseLine(rawIn: String, epochMillis: Long): CanFrame? {
        val raw = rawIn.trim().trim('>', '\r', '\n', ' ')
        if (raw.isEmpty()) return null

        val up = raw.uppercase()
        if (NOISE.any { up.startsWith(it) }) return null

        // Tokenize: prefer whitespace splitting; if none, chop into hex pairs.
        val tokens: List<String> = if (raw.contains(' ')) {
            raw.split(Regex("\\s+")).filter { it.isNotEmpty() }
        } else {
            // first 3 chars = 11-bit ID, remainder = byte pairs
            if (raw.length < 3) return null
            val id = raw.substring(0, 3)
            val rest = raw.substring(3)
            val bytes = rest.chunked(2)
            listOf(id) + bytes
        }
        if (tokens.size < 2) return null

        val id = tokens[0].toIntOrNull(16) ?: return null
        val data = ByteArray(tokens.size - 1)
        for (i in 1 until tokens.size) {
            val b = tokens[i].toIntOrNull(16) ?: return null
            data[i - 1] = (b and 0xFF).toByte()
        }
        return CanFrame(id = id, data = data, epochMillis = epochMillis, raw = raw)
    }
}
