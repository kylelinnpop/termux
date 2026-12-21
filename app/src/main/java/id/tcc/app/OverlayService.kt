package id.tcc.app

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.*
import android.view.*
import android.widget.*
import kotlin.math.abs

class OverlayService : Service() {
    companion object { var active = false }
    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var out: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            out.text = Runner.status + "\n" + Runner.output.takeLast(600)
            handler.postDelayed(this, 500)
        }
    }
    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("o", "Overlay", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "o").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Overlay Termux aktif").build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        wm = getSystemService(WindowManager::class.java)
        val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; y = 300
        }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bubble = TextView(this).apply {
            text = ">_"; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(108, 76, 241))
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setBackgroundColor(Color.argb(235, 14, 22, 52))
        }
        out = TextView(this).apply { setTextColor(Color.CYAN); textSize = 11f; maxLines = 10 }
        val d = resources.displayMetrics.density
        root.addView(bubble, (52 * d).toInt(), (52 * d).toInt())
        root.addView(panel, (240 * d).toInt(), -2)

        var x0 = 0; var y0 = 0; var tx = 0f; var ty = 0f; var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x0 = lp.x; y0 = lp.y; tx = e.rawX; ty = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - tx) + abs(e.rawY - ty) > 15) moved = true
                    if (moved) { lp.x = x0 + (e.rawX - tx).toInt(); lp.y = y0 + (e.rawY - ty).toInt(); wm.updateViewLayout(root, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    if (panel.visibility == View.GONE) { build(); panel.visibility = View.VISIBLE }
                    else panel.visibility = View.GONE
                }
            }
            true
        }
        wm.addView(root, lp)
        handler.post(refresh)
        active = true
    }

    private fun button(label: String, action: () -> Unit) =
        panel.addView(Button(this).apply { text = label; setOnClickListener { action() } })

    private fun build() {
        panel.removeAllViews()
        Store.scripts(this).take(5).forEach { s ->
            button("Run: ${s.name}") {
                if (Runner.risky(s.cmd)) Toast.makeText(this, "Berisiko: jalankan dari aplikasi", Toast.LENGTH_LONG).show()
                else Runner.run(this, s.cmd)
            }
        }
        button("Stop") { Runner.stop(this) }
        button("Restart") {
            if (!Runner.running && !Runner.risky(Runner.last)) Runner.run(this, Runner.last)
        }
        button("Buka aplikasi") { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        button("Tutup overlay") { stopSelf() }
        panel.addView(out)
    }

    override fun onDestroy() {
        active = false
        handler.removeCallbacks(refresh)
        wm.removeView(root)
        super.onDestroy()
    }
}
