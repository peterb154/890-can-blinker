package cc.cloudshift.canblinker.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import cc.cloudshift.canblinker.bluetooth.BluetoothCanClient
import cc.cloudshift.canblinker.core.CanFrame
import cc.cloudshift.canblinker.core.CanRepository
import cc.cloudshift.canblinker.decoder.FrameDecoder
import java.io.File

/**
 * Foreground service that owns the Bluetooth connection, decoding and session
 * logging. It is the *only* thing that touches the dongle. The UI binds to it
 * for control; the overlay never touches it (it only reads CanRepository).
 *
 * Both started (so it survives the Activity going away / screen off) and bound
 * (so the Activity can call connect/disconnect/session methods directly).
 */
class CanConnectionService : Service() {

    private lateinit var sessionLogger: SessionLogger
    private var client: BluetoothCanClient? = null

    inner class LocalBinder : Binder() {
        val service: CanConnectionService get() = this@CanConnectionService
    }

    private val binder = LocalBinder()

    override fun onCreate() {
        super.onCreate()
        sessionLogger = SessionLogger(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        disconnect()
        sessionLogger.stop()
        super.onDestroy()
    }

    // ----------------------- control API (called via binder) -----------------------

    /** Connect to an already-bonded ELM327. Caller must hold BLUETOOTH_CONNECT. */
    fun connect(device: BluetoothDevice) {
        disconnect()
        client = BluetoothCanClient(device, onFrame = ::handleFrame).also { it.start() }
    }

    fun disconnect() {
        client?.stop()
        client = null
        // Drop the foreground notification but stay alive while the Activity is
        // bound (so we can reconnect). Keep it if a session is still recording.
        if (!sessionLogger.isLogging) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    val isConnected: Boolean
        get() = CanRepository.connectionState == CanRepository.ConnectionState.CONNECTED

    // ----------------------- session logging (called via binder) -----------------------

    fun startSession(): File = sessionLogger.start()

    fun stopSession(): File? = sessionLogger.stop()

    fun markSession(label: String) = sessionLogger.mark(label)

    val isLogging: Boolean get() = sessionLogger.isLogging

    val currentSessionFile: File? get() = sessionLogger.currentFile

    // ----------------------- frame fan-out -----------------------

    private fun handleFrame(frame: CanFrame) {
        CanRepository.addFrame(frame)   // -> on-screen log
        FrameDecoder.decode(frame)      // -> CanRepository.signals (overlay/widgets)
        if (sessionLogger.isLogging) sessionLogger.write(frame) // -> capture file
    }

    // ----------------------- foreground notification -----------------------

    private fun startForegroundNotification() {
        val n: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("CanBlinker")
            .setContentText("CAN bus service running")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun createChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "CAN service",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Keeps the CAN bus connection alive in the background" }
        mgr.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "CanConnectionService"
        private const val CHANNEL_ID = "can_service"
        private const val NOTIF_ID = 1
    }
}
