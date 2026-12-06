package com.school.autoplay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.random.Random

class MainActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val sp = getSharedPreferences("p", 0)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 72, 48, 48)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        fun tv(t: String) = TextView(this).apply { text = t; textSize = 18f; setPadding(0, 24, 0, 24) }
        fun bt(t: String, f: () -> Unit) = Button(this).apply { text = t; textSize = 18f; setOnClickListener { f() } }

        root.addView(tv("1) فعّل خدمة «لاعب تلقائي» من إعدادات إمكانية الوصول"))
        root.addView(bt("فتح إعدادات إمكانية الوصول") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        root.addView(tv("2) اختر مستوى ذكاء الأداة"))
        val rg = RadioGroup(this)
        listOf("سهل", "متوسط", "صعب").forEachIndexed { i, n ->
            rg.addView(RadioButton(this).apply { text = n; id = 100 + i; textSize = 20f })
        }
        rg.check(100 + sp.getInt("level", 1))
        rg.setOnCheckedChangeListener { _, id -> sp.edit().putInt("level", id - 100).apply() }
        root.addView(rg)
        root.addView(tv("3) أظهر زر التشغيل، ثم افتح اللعبة (معسكر التدريب) واضغط ▶"))
        root.addView(bt("إظهار زر التشغيل") {
            val svc = AutoPlayService.inst
            if (svc == null) Toast.makeText(this, "فعّل الخدمة أولاً", Toast.LENGTH_LONG).show() else svc.showOverlay()
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }
}

class AutoPlayService : AccessibilityService() {
    companion object {
        var inst: AutoPlayService? = null
        // ===== معايرة لهاتف بشاشة طويلة (من لقطة المباراة) =====
        val CARD_X = floatArrayOf(0.31f, 0.50f, 0.68f, 0.875f)
        const val CARD_Y = 0.91f
        const val ELIXIR_Y = 0.978f
        const val ELIXIR_X0 = 0.27f
        const val ELIXIR_X1 = 0.968f
        const val ARENA_TOP = 0.46f
        const val ARENA_BOT = 0.60f
        val LANES = floatArrayOf(0.21f, 0.79f)
        const val THREAT_MIN = 10
    }

    private val h = Handler(Looper.getMainLooper())
    private var running = false
    private var btn: Button? = null

    override fun onServiceConnected() { inst = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() { running = false }
    override fun onDestroy() { inst = null; running = false; super.onDestroy() }

    private fun level() = getSharedPreferences("p", 0).getInt("level", 1)

    fun showOverlay() {
        if (btn != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        btn = Button(this).apply { text = "▶ تشغيل"; setOnClickListener { toggle() } }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 16; y = 240 }
        wm.addView(btn, lp)
    }

    private fun toggle() {
        running = !running
        btn?.text = if (running) "■ إيقاف" else "▶ تشغيل"
        if (running) tick()
    }

    private fun tick() {
        if (!running) return
        val delay = longArrayOf(3000, 1800, 1000)[level()]
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                r.hardwareBuffer.close()
                if (bmp != null) { decide(bmp); bmp.recycle() }
                h.postDelayed({ tick() }, delay)
            }
            override fun onFailure(code: Int) { h.postDelayed({ tick() }, 2000) }
        })
    }

    private fun elixir(b: Bitmap): Float {
        var n = 0
        val y = (ELIXIR_Y * b.height).toInt().coerceIn(0, b.height - 1)
        for (i in 0 until 40) {
            val x = ((ELIXIR_X0 + (ELIXIR_X1 - ELIXIR_X0) * i / 40f) * b.width).toInt().coerceIn(0, b.width - 1)
            val p = b.getPixel(x, y)
            if (Color.red(p) > 140 && Color.blue(p) > 140 && Color.green(p) < 120) n++
        }
        return n / 4f
    }

    private fun threat(b: Bitmap): Pair<Int, Int> {
        var l = 0
        var r = 0
        var y = (ARENA_TOP * b.height).toInt()
        val y1 = (ARENA_BOT * b.height).toInt().coerceAtMost(b.height - 1)
        while (y < y1) {
            var x = (0.05f * b.width).toInt()
            while (x < 0.95f * b.width) {
                val p = b.getPixel(x, y)
                if (Color.red(p) > 190 && Color.green(p) < 70 && Color.blue(p) < 70) {
                    if (x < b.width / 2) l++ else r++
                }
                x += 6
            }
            y += 6
        }
        return Pair(l, r)
    }

    private fun decide(b: Bitmap) {
        val el = elixir(b)
        Toast.makeText(this, "إكسير: $el", Toast.LENGTH_SHORT).show()
        val (l, r) = threat(b)
        val danger = l + r >= THREAT_MIN
        val side = if (l > r) 0 else 1
        var lane = Random.nextInt(2)
        var y = 0.54f
        val need: Int
        when (level()) {
            0 -> need = 8
            1 -> if (danger) { lane = side; need = 5 } else { need = 8; y = 0.50f }
            else -> if (danger) { lane = side; need = 3 } else { need = 7; y = 0.50f }
        }
        if (el >= need) play(Random.nextInt(4), LANES[lane] * b.width, y * b.height, b.width, b.height)
    }

    private fun play(slot: Int, x: Float, y: Float, w: Int, hgt: Int) {
        tap(CARD_X[slot] * w, CARD_Y * hgt)
        h.postDelayed({ tap(x, y) }, 450)
    }

    private fun tap(x: Float, y: Float) {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 60))
            .build()
        dispatchGesture(g, null, null)
    }
}
