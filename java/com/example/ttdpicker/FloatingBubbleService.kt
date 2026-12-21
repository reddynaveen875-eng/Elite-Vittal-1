package com.example.ttdpicker

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class FloatingBubbleService : Service() {

    companion object {
        const val ACTION_STOP = "com.example.ttdpicker.STOP"
        private const val CHANNEL_ID = "elite_vittal_button"
        private const val NOTIF_ID = 7
        @Volatile var running = false
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var badge: View? = null
    private var toggleTv: TextView? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun logo(): Drawable? {
        val id = resources.getIdentifier("ic_launcher_fg", "drawable", packageName)
        return if (id != 0) getDrawable(id) else null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        showBubble()
        PickerService.onStateChange = { refreshState() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        PickerService.onStateChange = null
        hidePanel()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        running = false
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Floating button", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, FloatingBubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val small = android.R.drawable.ic_menu_edit
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Stop", stop
        ).build()
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(small)
            .setContentTitle("Elite Vittal floating button is on")
            .setContentText("Tap to open settings")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(stopAction)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun newParams(w: Int, h: Int, x: Int, y: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x; this.y = y
    }

    private fun showBubble() {
        if (bubble != null) return
        val size = dp(56)
        val dm = resources.displayMetrics
        val v = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF07123A.toInt()) }
            elevation = dp(6).toFloat()
            val img = ImageView(this@FloatingBubbleService).apply {
                setImageDrawable(logo())
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            val dot = View(this@FloatingBubbleService).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(0xFF2E7D32.toInt()); setStroke(dp(2), 0xFFFFFFFF.toInt())
                }
                visibility = View.GONE
            }
            addView(dot, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(2); rightMargin = dp(2)
            })
            badge = dot
        }
        val lp = newParams(size, size, dm.widthPixels - size - dp(8), dp(220))
        attachDrag(v, v, lp) { if (panel == null) showPanel() else hidePanel() }
        try {
            wm.addView(v, lp); bubble = v; bubbleLp = lp; refreshState()
        } catch (_: Exception) {
            Toast.makeText(this, "Allow Display over other apps first", Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    private fun styledButton(label: String, bg: Int, fg: Int, size: Float, onClick: () -> Unit) =
        Button(this).apply {
            text = label; isAllCaps = false; setTextColor(fg); textSize = size
            background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(12).toFloat() }
            stateListAnimator = null; setOnClickListener { onClick() }
        }

    private fun showPanel() {
        if (panel != null) return
        val b = bubbleLp ?: return
        val dm = resources.displayMetrics
        val w = min(dp(280), dm.widthPixels - dp(16))
        val estH = dp(460)
        val x = (b.x + dp(56) - w).coerceIn(dp(8), max(dp(8), dm.widthPixels - w - dp(8)))
        var y = b.y + dp(56) + dp(8)
        if (y + estH > dm.heightPixels - dp(24)) y = max(dp(24), b.y - estH - dp(8))
        val lp = newParams(w, WindowManager.LayoutParams.WRAP_CONTENT, x, y)

        val r = dp(16).toFloat()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = r; setStroke(dp(1), 0xFFCCCCCC.toInt()) }
            elevation = dp(10).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, 0, 0)
            background = GradientDrawable().apply { setColor(0xFF07123A.toInt()); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        }
        header.addView(ImageView(this).apply { setImageDrawable(logo()) }, LinearLayout.LayoutParams(dp(26), dp(26)))
        header.addView(TextView(this).apply {
            text = "  Elite Vittal"; setTextColor(0xFFE6B422.toInt()); textSize = 15f; setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "X"; setTextColor(0xFFFFFFFF.toInt()); textSize = 18f; gravity = Gravity.CENTER
            setOnClickListener { hidePanel() }
        }, LinearLayout.LayoutParams(dp(48), dp(44)))
        root.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(12)) }
        val toggle = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 14f; setTypeface(typeface, Typeface.BOLD)
            setOnClickListener { onToggle() }
        }
        toggleTv = toggle; styleToggle()
        body.addView(toggle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) })

        val match = LinearLayout.LayoutParams.MATCH_PARENT
        body.addView(styledButton("Fill everything in order", 0xFF07123A.toInt(), 0xFFE6B422.toInt(), 16f) { runMode(4) },
            LinearLayout.LayoutParams(match, dp(50)))
        body.addView(styledButton("Full flow: date -> Review", 0xFF2E7D32.toInt(), 0xFFFFFFFF.toInt(), 14f) { runMode(5) },
            LinearLayout.LayoutParams(match, dp(46)).apply { topMargin = dp(8) })
        body.addView(styledButton("Fill only what is missing", 0xFFEDE7F6.toInt(), 0xFF4527A0.toInt(), 14f) { runMode(3) },
            LinearLayout.LayoutParams(match, dp(42)).apply { topMargin = dp(8) })
        body.addView(styledButton("Fill remaining IDs", 0xFFEDE7F6.toInt(), 0xFF4527A0.toInt(), 14f) { runMode(1) },
            LinearLayout.LayoutParams(match, dp(42)).apply { topMargin = dp(8) })
        body.addView(styledButton("Emergency Stop", 0xFFB3261E.toInt(), 0xFFFFFFFF.toInt(), 14f) {
            PickerService.instance?.emergencyStop("Emergency stop from bubble")
            hidePanel()
        }, LinearLayout.LayoutParams(match, dp(42)).apply { topMargin = dp(8) })

        root.addView(body, LinearLayout.LayoutParams(match, LinearLayout.LayoutParams.WRAP_CONTENT))
        attachDrag(header, root, lp, null)
        runCatching { wm.addView(root, lp); panel = root }
    }

    private fun hidePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null; toggleTv = null
    }

    private fun styleToggle() {
        val tv = toggleTv ?: return
        val on = PickerService.instance != null
        tv.text = if (on) "Accessibility ON (tap to turn off)" else "Accessibility OFF (tap to turn on)"
        tv.setTextColor(0xFFFFFFFF.toInt())
        tv.background = GradientDrawable().apply {
            setColor(if (on) 0xFF2E7D32.toInt() else 0xFFB3261E.toInt()); cornerRadius = dp(12).toFloat()
        }
    }

    private fun refreshState() {
        badge?.visibility = if (PickerService.instance != null) View.VISIBLE else View.GONE
        styleToggle()
    }

    private fun onToggle() {
        val svc = PickerService.instance
        if (svc != null) {
            svc.disableSelf()
            Toast.makeText(this, "Accessibility OFF", Toast.LENGTH_SHORT).show()
            handler.postDelayed({ refreshState() }, 500L)
        } else if (A11y.enable(this)) {
            Toast.makeText(this, "Accessibility ON", Toast.LENGTH_SHORT).show()
            handler.postDelayed({ refreshState() }, 900L)
        } else {
            hidePanel()
            A11y.openSettings(this)
        }
    }

    private fun runMode(mode: Int) {
        hidePanel()
        handler.postDelayed({
            if (!A11y.runWhenReady(this, false, mode)) {
                Toast.makeText(this, "Turn on Elite Vittal in Accessibility", Toast.LENGTH_LONG).show()
                A11y.openSettings(this)
            }
        }, 200L)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(handle: View, target: View, lp: WindowManager.LayoutParams, onTap: (() -> Unit)?) {
        var startX = 0; var startY = 0; var downX = 0f; var downY = 0f; var moved = false
        val slop = dp(8)
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startX = lp.x; startY = lp.y; downX = e.rawX; downY = e.rawY; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt(); val dy = (e.rawY - downY).toInt()
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) moved = true
                    if (moved) { lp.x = startX + dx; lp.y = startY + dy; clamp(lp, target); runCatching { wm.updateViewLayout(target, lp) } }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) onTap?.invoke(); true }
                else -> false
            }
        }
    }

    private fun clamp(lp: WindowManager.LayoutParams, v: View) {
        val dm = resources.displayMetrics
        val w = if (v.width > 0) v.width else max(lp.width, 0)
        val h = if (v.height > 0) v.height else max(lp.height, 0)
        lp.x = lp.x.coerceIn(0, max(0, dm.widthPixels - w))
        lp.y = lp.y.coerceIn(0, max(0, dm.heightPixels - h))
    }
}
