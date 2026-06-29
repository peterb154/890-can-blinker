package cc.cloudshift.canblinker.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import cc.cloudshift.canblinker.R
import cc.cloudshift.canblinker.core.CanRepository
import cc.cloudshift.canblinker.decoder.SignalTable
import kotlin.math.abs

/**
 * PHASE 2 — floating overlay drawn over DMD2 with TYPE_APPLICATION_OVERLAY.
 *
 * This is a working skeleton: it draws draggable left/right blinker arrows and
 * blinks them at the flash cadence whenever CanRepository reports the blinker
 * signals as on. It is fully independent of the connection service — it only
 * *reads* decoded signals. The moment you add BLINKER_LEFT/RIGHT to SignalTable,
 * this lights up with zero changes here.
 *
 * Start it with: startService(Intent(ctx, OverlayService::class.java))
 * Stop  it with: stopService(...) — see MainActivity's overlay toggle.
 *
 * Requires SYSTEM_ALERT_WINDOW ("Display over other apps") granted in Settings.
 */
class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlay: View? = null
    private var leftArrow: ImageView? = null
    private var rightArrow: ImageView? = null

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var lp: WindowManager.LayoutParams

    // Drives the on/off blink animation independent of CAN cadence.
    private var blinkOn = false

    private val poll = object : Runnable {
        override fun run() {
            updateFromSignals()
            ui.postDelayed(this, POLL_MS)
        }
    }

    private val blink = object : Runnable {
        override fun run() {
            blinkOn = !blinkOn
            applyBlink()
            ui.postDelayed(this, BLINK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        startForegroundNotification()
        addOverlay()
        ui.post(poll)
        ui.post(blink)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        removeOverlay()
        super.onDestroy()
    }

    // ----------------------- overlay window -----------------------

    private fun addOverlay() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay, null)
        leftArrow = view.findViewById(R.id.arrow_left)
        rightArrow = view.findViewById(R.id.arrow_right)

        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            // Not focusable / not touch-modal so taps pass through to DMD2,
            // except on the overlay itself (which we use for dragging).
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 160
        }

        attachDragHandler(view)
        windowManager.addView(view, lp)
        overlay = view
        applyBlink()
    }

    private fun removeOverlay() {
        overlay?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlay = null
    }

    /** Drag-to-move: track finger and update window x/y. */
    private fun attachDragHandler(view: View) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > TOUCH_SLOP || abs(dy) > TOUCH_SLOP) dragging = true
                    lp.x = startX + dx
                    lp.y = startY + dy
                    windowManager.updateViewLayout(view, lp)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    // ----------------------- signal -> view -----------------------

    @Volatile private var leftActive = false
    @Volatile private var rightActive = false

    private fun updateFromSignals() {
        leftActive = (CanRepository.signal(SignalTable.BLINKER_LEFT) ?: 0.0) != 0.0
        rightActive = (CanRepository.signal(SignalTable.BLINKER_RIGHT) ?: 0.0) != 0.0
        applyBlink()
    }

    /** Visible only when active AND in the "on" half of the blink cycle. */
    private fun applyBlink() {
        leftArrow?.alpha = if (leftActive && blinkOn) 1f else INACTIVE_ALPHA
        rightArrow?.alpha = if (rightActive && blinkOn) 1f else INACTIVE_ALPHA
    }

    // ----------------------- foreground notification -----------------------

    private fun startForegroundNotification() {
        val n: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("CanBlinker overlay")
            .setContentText("Floating overlay active")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun createChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Overlay", NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        private const val CHANNEL_ID = "can_overlay"
        private const val NOTIF_ID = 2
        private const val POLL_MS = 100L          // how often we re-read signals
        private const val BLINK_MS = 350L         // flash cadence (~1.4 Hz, KTM-ish)
        private const val INACTIVE_ALPHA = 0.12f  // dim ghost when off, for placement
        private const val TOUCH_SLOP = 12
    }
}
