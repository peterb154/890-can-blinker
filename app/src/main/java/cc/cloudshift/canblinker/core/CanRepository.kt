package cc.cloudshift.canblinker.core

import android.os.Handler
import android.os.Looper
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Process-wide singleton that decouples the producer (CanConnectionService, on a
 * background thread) from the consumers (MainActivity UI, OverlayService).
 *
 * Design choice: instead of coroutines/Flow we use plain thread-safe collections
 * plus a main-thread Handler for the few low-frequency events (connection state).
 * High-frequency data (frames, decoded signals) is *pulled* by consumers on a
 * timer rather than pushed per-frame, so a busy CAN bus never floods the UI thread.
 *
 *  - [recentFrames]  ring buffer of the latest frames, for the scrolling log.
 *  - [signals]       latest decoded value per signal name, for the overlay.
 *  - [connectionState] + listeners, delivered on the main thread.
 */
object CanRepository {

    enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

    private const val MAX_LOG_FRAMES = 500

    private val mainHandler = Handler(Looper.getMainLooper())

    // ---- frame ring buffer (for the on-screen log) ----
    private val frameBuffer = ArrayDeque<CanFrame>(MAX_LOG_FRAMES)
    private val frameLock = Any()

    // ---- decoded signals (for the overlay / future widgets) ----
    /** name -> latest value, e.g. "gear" -> 3.0, "blinker_left" -> 1.0. Thread-safe. */
    val signals = ConcurrentHashMap<String, Double>()

    // ---- connection state ----
    @Volatile
    var connectionState: ConnectionState = ConnectionState.DISCONNECTED
        private set

    @Volatile
    var statusMessage: String = "Disconnected"
        private set

    /** Total frames seen this connection, for a simple throughput readout. */
    @Volatile
    var frameCount: Long = 0L
        private set

    fun interface StateListener {
        fun onState(state: ConnectionState, message: String)
    }

    private val stateListeners = CopyOnWriteArrayList<StateListener>()

    fun addStateListener(l: StateListener) {
        stateListeners.add(l)
        // fire current state immediately so a freshly-bound UI is correct
        mainHandler.post { l.onState(connectionState, statusMessage) }
    }

    fun removeStateListener(l: StateListener) = stateListeners.remove(l)

    // -------------------- producer API (background thread) --------------------

    fun addFrame(frame: CanFrame) {
        synchronized(frameLock) {
            if (frameBuffer.size >= MAX_LOG_FRAMES) frameBuffer.pollFirst()
            frameBuffer.addLast(frame)
        }
        frameCount++
    }

    fun setState(state: ConnectionState, message: String) {
        connectionState = state
        statusMessage = message
        if (state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR) {
            frameCount = 0L
        }
        mainHandler.post { stateListeners.forEach { it.onState(state, message) } }
    }

    // -------------------- consumer API (any thread) --------------------

    /** Snapshot copy of the current frame buffer, oldest first. */
    fun snapshotFrames(): List<CanFrame> = synchronized(frameLock) { frameBuffer.toList() }

    fun clearFrames() {
        synchronized(frameLock) { frameBuffer.clear() }
        frameCount = 0L
    }

    fun signal(name: String): Double? = signals[name]
}
