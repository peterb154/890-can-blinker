package cc.cloudshift.canblinker.service

import android.content.Context
import android.util.Log
import cc.cloudshift.canblinker.core.CanFrame
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Appends every captured frame to a CSV-ish line file, one session per file, in
 * the app's external files dir (no permission needed, and pullable over adb).
 *
 * File location on device:
 *   /sdcard/Android/data/cc.cloudshift.canblinker/files/sessions/session-YYYYMMDD-HHMMSS.log
 *
 * Line format (stable, easy to grep/diff for PID discovery):
 *   <epochMillis>,<ID hex>,<dlc>,<b0 b1 ... space-separated hex>
 */
class SessionLogger(context: Context) {

    private val dir: File = File(context.getExternalFilesDir(null), "sessions").apply { mkdirs() }
    private var writer: BufferedWriter? = null
    private var file: File? = null
    private val lock = Any()

    /** Marker line you can drop into the log from the UI to bracket an event. */
    fun mark(label: String) = synchronized(lock) {
        writer?.apply {
            write("# MARK ${System.currentTimeMillis()} $label")
            newLine()
            flush()
        }
    }

    fun start(): File = synchronized(lock) {
        stopLocked()
        val name = "session-${STAMP.format(Date())}.log"
        val f = File(dir, name)
        writer = BufferedWriter(FileWriter(f, true)).also {
            it.write("# CanBlinker session start ${System.currentTimeMillis()}")
            it.newLine()
            it.write("# epochMillis,id,dlc,data")
            it.newLine()
            it.flush()
        }
        file = f
        Log.i(TAG, "session logging to ${f.absolutePath}")
        f
    }

    fun write(frame: CanFrame) = synchronized(lock) {
        val w = writer ?: return
        w.write(frame.epochMillis.toString())
        w.write(",")
        w.write(frame.idHex())
        w.write(",")
        w.write(frame.data.size.toString())
        w.write(",")
        w.write(dataHex(frame.data))
        w.newLine()
    }

    /** Flush + close. Returns the file just written, if any. */
    fun stop(): File? = synchronized(lock) {
        val f = file
        stopLocked()
        f
    }

    val isLogging: Boolean get() = synchronized(lock) { writer != null }

    val currentFile: File? get() = synchronized(lock) { file }

    private fun stopLocked() {
        try {
            writer?.flush()
            writer?.close()
        } catch (e: Exception) {
            Log.w(TAG, "closing session", e)
        }
        writer = null
    }

    private fun dataHex(data: ByteArray): String {
        val sb = StringBuilder(data.size * 3)
        for (b in data) {
            sb.append(HEX[(b.toInt() ushr 4) and 0xF])
            sb.append(HEX[b.toInt() and 0xF])
            sb.append(' ')
        }
        return sb.toString().trimEnd()
    }

    companion object {
        private const val TAG = "SessionLogger"
        private val HEX = "0123456789ABCDEF".toCharArray()
        private val STAMP = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    }
}
