package cc.cloudshift.canblinker.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import cc.cloudshift.canblinker.core.CanFrame
import cc.cloudshift.canblinker.core.CanRepository
import cc.cloudshift.canblinker.core.CanRepository.ConnectionState
import cc.cloudshift.canblinker.elm.Elm327
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Owns a single RFCOMM connection to an ELM327 dongle and the streaming read loop.
 *
 * Lifecycle: [start] spawns one worker thread that connects, runs the ELM init
 * sequence, enters monitor mode, then streams frames until [stop] (or an error).
 * All connection-state changes go through [CanRepository]; every parsed frame is
 * handed to [onFrame] (the service wires that to the decoder + session logger).
 *
 * Permission note: the caller (service/UI) is responsible for holding
 * BLUETOOTH_CONNECT before constructing this. Hence @SuppressLint here.
 */
@SuppressLint("MissingPermission")
class BluetoothCanClient(
    private val device: BluetoothDevice,
    private val onFrame: (CanFrame) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    @Volatile private var running = false
    @Volatile private var socket: BluetoothSocket? = null
    private var worker: Thread? = null

    fun start() {
        if (running) return
        running = true
        worker = Thread(::run, "can-rfcomm").also { it.start() }
    }

    fun stop() {
        running = false
        try {
            socket?.close()
        } catch (e: Exception) {
            Log.w(TAG, "socket close on stop", e)
        }
        socket = null
    }

    private fun run() {
        CanRepository.setState(ConnectionState.CONNECTING, "Connecting to ${deviceLabel()}…")
        val sock: BluetoothSocket
        try {
            sock = device.createRfcommSocketToServiceRecord(SPP_UUID)
            socket = sock
            // Discovery is heavy and will stall connect(); make sure it's off.
            BluetoothAdapter.getDefaultAdapter()?.cancelDiscovery()
            sock.connect()
        } catch (e: Exception) {
            Log.e(TAG, "connect failed", e)
            CanRepository.setState(ConnectionState.ERROR, "Connect failed: ${e.message}")
            cleanup()
            return
        }

        try {
            val input = sock.inputStream
            val output = sock.outputStream

            initDongle(input, output)
            val monitorCmd = selectMonitorMode(input, output)
            CanRepository.setState(ConnectionState.CONNECTED, "Streaming ($monitorCmd) from ${deviceLabel()}")

            streamFrames(input)
            // streamFrames only returns without throwing if the stream closed on us.
            if (running) {
                CanRepository.setState(ConnectionState.ERROR, "Dongle stream ended")
            }
        } catch (e: Exception) {
            if (running) {
                Log.e(TAG, "stream error", e)
                CanRepository.setState(ConnectionState.ERROR, "Stream error: ${e.message}")
            }
        } finally {
            cleanup()
            if (!running) {
                CanRepository.setState(ConnectionState.DISCONNECTED, "Disconnected")
            }
        }
    }

    /** Run the fixed init command list, waiting for the prompt after each. */
    private fun initDongle(input: InputStream, output: OutputStream) {
        for (cmd in Elm327.INIT_COMMANDS) {
            val reply = sendCommand(input, output, cmd)
            Log.d(TAG, "init $cmd -> ${reply.replace("\r", "\\r")}")
        }
    }

    /** Try STMA; if the clone rejects it, fall back to ATMA. Returns the command used. */
    private fun selectMonitorMode(input: InputStream, output: OutputStream): String {
        val reply = sendCommand(input, output, Elm327.MONITOR_PRIMARY)
        if (Elm327.isUnsupported(reply)) {
            Log.w(TAG, "STMA unsupported (reply='${reply.trim()}'), falling back to ATMA")
            // Send a CR first to make sure we're back at a prompt, then ATMA.
            sendRaw(output, "")
            drain(input)
            writeCommand(output, Elm327.MONITOR_FALLBACK)
            return Elm327.MONITOR_FALLBACK
        }
        // STMA accepted: the device is already streaming, nothing more to send.
        return Elm327.MONITOR_PRIMARY
    }

    /** Continuous read loop: split on CR, parse, hand off. Runs until stop/error. */
    private fun streamFrames(input: InputStream) {
        val buf = ByteArray(1024)
        val line = StringBuilder(64)
        while (running) {
            val n = input.read(buf)
            if (n < 0) break // stream closed
            for (i in 0 until n) {
                val c = buf[i].toInt().toChar()
                if (c == '\r' || c == '\n') {
                    if (line.isNotEmpty()) {
                        Elm327.parseLine(line.toString(), now())?.let(onFrame)
                        line.setLength(0)
                    }
                } else if (c == '>') {
                    // prompt mid-stream: monitor stopped (e.g. buffer full); ignore
                    line.setLength(0)
                } else {
                    line.append(c)
                }
            }
        }
    }

    // -------- low-level command/response used only during init --------

    private fun writeCommand(output: OutputStream, cmd: String) {
        output.write((cmd + Elm327.CR).toByteArray())
        output.flush()
    }

    private fun sendRaw(output: OutputStream, s: String) {
        output.write((s + Elm327.CR).toByteArray())
        output.flush()
    }

    /** Write a command and read the reply up to the '>' prompt (or timeout). */
    private fun sendCommand(input: InputStream, output: OutputStream, cmd: String): String {
        writeCommand(output, cmd)
        val sb = StringBuilder()
        val deadline = now() + COMMAND_TIMEOUT_MS
        while (now() < deadline) {
            if (input.available() > 0) {
                val c = input.read()
                if (c < 0) break
                val ch = c.toChar()
                if (ch == '>') break
                sb.append(ch)
            } else {
                Thread.sleep(5)
            }
        }
        return sb.toString()
    }

    private fun drain(input: InputStream) {
        try {
            while (input.available() > 0) input.read()
        } catch (_: Exception) {
        }
    }

    private fun cleanup() {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
    }

    private fun deviceLabel(): String = device.name ?: device.address

    companion object {
        private const val TAG = "BluetoothCanClient"
        private const val COMMAND_TIMEOUT_MS = 5000L

        /** Standard Serial Port Profile UUID — what every ELM327 advertises. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
