package id.tcc.app

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import kotlin.math.abs

class OverlayService : Service() {
    companion object { var active = false }
    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var root: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var scripts: LinearLayout
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var out: TextView
    private lateinit var scroll: ScrollView
    private var confirmed: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            status.text = Runner.status
            if (out.text.toString() != Runner.output) {
                // Ikuti output terbaru hanya kalau posisi scroll sedang di bawah
                val atBottom = !scroll.canScrollVertically(1)
                out.text = Runner.output
                if (atBottom) scroll.post { scroll.scrollTo(0, out.height) }
            }
            handler.postDelayed(this, 500)
        }
    }
    override fun onBind(i: Intent?) = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("o", "Overlay", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "o").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Overlay Termux aktif").build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        wm = getSystemService(WindowManager::class.java)
        lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setBackgroundColor(Color.argb(240, 14, 22, 52))
        }
        input = EditText(this).apply {
            hint = "Ketik command…"; textSize = 14f
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            setSingleLine(); imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, _, _ -> submit(); true }
            setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_DOWN) keyboard(true); false }
        }
        panel.addView(input, -1, -2)
        row(panel, "Run" to { submit() }, "Stop" to { Runner.stop(this) }, "Ulang" to { execute(Runner.last) })
        scripts = LinearLayout(this)
        panel.addView(HorizontalScrollView(this).apply { addView(scripts) })
        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 11f }
        panel.addView(status)
        out = TextView(this).apply { setTextColor(Color.CYAN); textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE }
        scroll = ScrollView(this).apply { addView(out) }
        panel.addView(scroll, -1, dp(180))
        row(panel,
            "Bersihkan" to { Runner.output = "" },
            "Aplikasi" to { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            "Tutup" to { stopSelf() })

        root.addView(bubble, dp(52), dp(52))
        root.addView(panel, dp(280), -2)
        // Sentuhan di luar overlay mengembalikan keyboard ke aplikasi lain
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) keyboard(false); false }

        var x0 = 0; var y0 = 0; var tx = 0f; var ty = 0f; var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x0 = lp.x; y0 = lp.y; tx = e.rawX; ty = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - tx) + abs(e.rawY - ty) > 15) moved = true
                    if (moved) { lp.x = x0 + (e.rawX - tx).toInt(); lp.y = y0 + (e.rawY - ty).toInt(); wm.updateViewLayout(root, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    if (panel.visibility == View.GONE) { loadScripts(); panel.visibility = View.VISIBLE }
                    else { keyboard(false); panel.visibility = View.GONE }
                }
            }
            true
        }
        wm.addView(root, lp)
        handler.post(refresh)
        active = true
    }

    private fun row(parent: LinearLayout, vararg items: Pair<String, () -> Unit>) {
        val line = LinearLayout(this)
        items.forEach { (label, action) ->
            line.addView(Button(this).apply { text = label; textSize = 11f; setOnClickListener { action() } },
                LinearLayout.LayoutParams(0, -2, 1f))
        }
        parent.addView(line, -1, -2)
    }

    private fun loadScripts() {
        scripts.removeAllViews()
        Store.scripts(this).forEach { s ->
            scripts.addView(Button(this).apply {
                text = s.name; textSize = 11f
                setOnClickListener { execute(s.cmd) }
            })
        }
    }

    private fun keyboard(on: Boolean) {
        val imm = getSystemService(InputMethodManager::class.java)
        if (on) {
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            lp.y = minOf(lp.y, dp(30))
        } else {
            imm.hideSoftInputFromWindow(root.windowToken, 0)
            input.clearFocus()
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        wm.updateViewLayout(root, lp)
        if (on) input.postDelayed({ input.requestFocus(); imm.showSoftInput(input, 0) }, 150)
    }

    private fun submit() {
        if (Runner.running) { Runner.sendInput(input.text.toString()); input.setText(""); return }
        execute(input.text.toString().trim())
    }

    private fun execute(cmd: String) {
        if (cmd.isBlank()) return
        if (Runner.running) { toast("Masih ada proses berjalan, tekan Stop dulu"); return }
        if (Runner.risky(cmd) && confirmed != cmd) {
            confirmed = cmd
            toast("Command berisiko. Tekan sekali lagi untuk menjalankan")
            return
        }
        confirmed = null
        keyboard(false)
        input.setText("")
        Runner.run(this, cmd)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        active = false
        handler.removeCallbacks(refresh)
        wm.removeView(root)
        super.onDestroy()
    }
}
