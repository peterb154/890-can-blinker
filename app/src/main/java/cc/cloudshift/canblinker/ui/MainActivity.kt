package cc.cloudshift.canblinker.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import cc.cloudshift.canblinker.R
import cc.cloudshift.canblinker.core.CanRepository
import cc.cloudshift.canblinker.service.CanConnectionService
import cc.cloudshift.canblinker.service.OverlayService

/**
 * Phase 1 UI: device picker, connect/disconnect, scrolling raw-frame log, and
 * session capture. Also hosts the Phase 2 overlay on/off toggle.
 *
 * The Activity is a thin controller: it binds to CanConnectionService for
 * control, and pulls display data from CanRepository on a UI timer (so a busy
 * bus never floods the main thread).
 */
class MainActivity : Activity() {

    private lateinit var spinner: Spinner
    private lateinit var statusText: TextView
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var connectButton: Button
    private lateinit var disconnectButton: Button
    private lateinit var sessionButton: Button
    private lateinit var markButton: Button
    private lateinit var overlayButton: Button

    private var devices: List<BluetoothDevice> = emptyList()

    private var service: CanConnectionService? = null
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as CanConnectionService.LocalBinder).service
            syncButtons()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            renderLog()
            ui.postDelayed(this, REFRESH_MS)
        }
    }

    private val stateListener = CanRepository.StateListener { _, message ->
        statusText.text = message
        syncButtons()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        spinner = findViewById(R.id.device_spinner)
        statusText = findViewById(R.id.status_text)
        logText = findViewById(R.id.log_text)
        logScroll = findViewById(R.id.log_scroll)
        connectButton = findViewById(R.id.connect_button)
        disconnectButton = findViewById(R.id.disconnect_button)
        sessionButton = findViewById(R.id.session_button)
        markButton = findViewById(R.id.mark_button)
        overlayButton = findViewById(R.id.overlay_button)

        connectButton.setOnClickListener { onConnect() }
        disconnectButton.setOnClickListener { service?.disconnect() }
        findViewById<Button>(R.id.refresh_button).setOnClickListener { populateDevices() }
        findViewById<Button>(R.id.clear_button).setOnClickListener {
            CanRepository.clearFrames()
            logText.text = ""
        }
        sessionButton.setOnClickListener { onToggleSession() }
        markButton.setOnClickListener { onMark() }
        overlayButton.setOnClickListener { onToggleOverlay() }

        requestNeededPermissions()
    }

    override fun onStart() {
        super.onStart()
        // Bind for control only. We do NOT promote to a foreground service here:
        // on Android 14 a connectedDevice FGS started before BLUETOOTH_CONNECT is
        // granted throws. We promote lazily in onConnect(), once permission is in
        // hand. BIND_AUTO_CREATE creates the (background) service without that rule.
        val intent = Intent(this, CanConnectionService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)

        CanRepository.addStateListener(stateListener)
        ui.post(refresh)
        populateDevices()
    }

    override fun onStop() {
        super.onStop()
        CanRepository.removeStateListener(stateListener)
        ui.removeCallbacks(refresh)
        try {
            unbindService(serviceConnection)
        } catch (_: Exception) {
        }
    }

    // ----------------------- actions -----------------------

    @SuppressLint("MissingPermission")
    private fun onConnect() {
        if (!hasBluetoothPermission()) {
            requestNeededPermissions()
            return
        }
        val device = devices.getOrNull(spinner.selectedItemPosition)
        if (device == null) {
            toast(getString(R.string.no_paired_devices))
            return
        }
        val svc = service ?: run { toast("Service not ready, try again"); return }
        // Promote to a foreground service now that we hold BLUETOOTH_CONNECT, so it
        // survives the screen going off / DMD2 in the foreground.
        startForegroundService(Intent(this, CanConnectionService::class.java))
        svc.connect(device)
    }

    private fun onToggleSession() {
        val svc = service ?: return
        if (svc.isLogging) {
            val file = svc.stopSession()
            sessionButton.text = getString(R.string.start_session)
            markButton.isEnabled = false
            toast("Saved: ${file?.absolutePath ?: "?"}")
        } else {
            val file = svc.startSession()
            sessionButton.text = getString(R.string.stop_session)
            markButton.isEnabled = true
            toast("Logging to ${file.name}")
        }
    }

    private fun onMark() {
        // Quick event bracket for PID discovery, e.g. tap right before/after
        // flicking the blinker. Timestamped line lands in the session file.
        service?.markSession("event @${System.currentTimeMillis()}")
        toast("Marked")
    }

    private fun onToggleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            // Special permission — deep-link the user to the system toggle.
            toast("Enable 'Display over other apps' for CanBlinker")
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
            return
        }
        val intent = Intent(this, OverlayService::class.java)
        if (overlayRunning) {
            stopService(intent)
            overlayRunning = false
            overlayButton.text = getString(R.string.overlay_on)
        } else {
            startForegroundService(intent)
            overlayRunning = true
            overlayButton.text = "Overlay ✓"
        }
    }

    private var overlayRunning = false

    // ----------------------- rendering -----------------------

    private fun renderLog() {
        val frames = CanRepository.snapshotFrames()
        if (frames.isEmpty()) return
        val atBottom = isScrolledToBottom()
        val sb = StringBuilder(frames.size * 32)
        for (f in frames) {
            sb.append(f.toLogLine()).append('\n')
        }
        logText.text = sb
        statusText.text = "${CanRepository.statusMessage}  •  ${CanRepository.frameCount} frames"
        if (atBottom) ui.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun isScrolledToBottom(): Boolean {
        val child = logScroll.getChildAt(0) ?: return true
        val diff = child.bottom - (logScroll.height + logScroll.scrollY)
        return diff <= 8
    }

    private fun syncButtons() {
        val connected = CanRepository.connectionState == CanRepository.ConnectionState.CONNECTED
        val connecting = CanRepository.connectionState == CanRepository.ConnectionState.CONNECTING
        connectButton.isEnabled = !connected && !connecting
        disconnectButton.isEnabled = connected || connecting
    }

    // ----------------------- devices & permissions -----------------------

    @SuppressLint("MissingPermission")
    private fun populateDevices() {
        if (!hasBluetoothPermission()) return
        val adapter = (getSystemService(BluetoothManager::class.java))?.adapter
            ?: BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) {
            statusText.text = "Bluetooth is off — enable it in Settings"
            return
        }
        devices = adapter.bondedDevices?.toList() ?: emptyList()
        val labels = devices.map { "${it.name ?: "?"}  (${it.address})" }
            .ifEmpty { listOf(getString(R.string.no_paired_devices)) }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
    }

    private fun hasBluetoothPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true // legacy permissions are install-time
        }

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isNotEmpty()) requestPermissions(needed.toTypedArray(), REQ_PERMS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS) populateDevices()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_PERMS = 100
        private const val REFRESH_MS = 150L
    }
}
