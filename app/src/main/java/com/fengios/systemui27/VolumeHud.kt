package com.fengios.systemui27

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Latar sintetis untuk pratinjau di dalam aplikasi. */
object VolumePreviewArt {
    fun draw(c: Canvas, w: Float, h: Float, d: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w, h, Color.parseColor("#C58B45"), Color.parseColor("#5E3B1E"), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        val cols = intArrayOf(Color.parseColor("#E8E8ED"), Color.parseColor("#D8D8DE"), Color.parseColor("#F2F2F7"))
        val tx = intArrayOf(Color.parseColor("#0A84FF"), Color.parseColor("#1C1C1E"), Color.parseColor("#FF2D55"))
        for (i in 0..2) {
            val l = 78f * d
            val t = (14f + i * 82f) * d
            p.color = cols[i]
            c.drawRoundRect(RectF(l, t, l + 60f * d, t + 60f * d), 14f * d, 14f * d, p)
            p.color = tx[i]
            c.drawCircle(l + 30f * d, t + 30f * d, 15f * d, p)
            p.color = Color.argb(200, 255, 255, 255)
            c.drawRoundRect(RectF(l + 6f * d, t + 66f * d, l + 54f * d, t + 72f * d), 3f * d, 3f * d, p)
        }
        p.color = Color.argb(70, 255, 255, 255)
        c.drawRoundRect(RectF(w * 0.55f, 20f * d, w - 16f * d, 80f * d), 18f * d, 18f * d, p)
        c.drawRoundRect(RectF(w * 0.55f, 96f * d, w - 16f * d, 156f * d), 18f * d, 18f * d, p)
    }
}

/** Pill volume iOS 27 (kaca cair). Dipakai di jendela overlay dan di pratinjau aplikasi. */
class VolumeHudView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density

    var horizontal = false
    var scaleF = 1f
    var showLabel = true
    var touchable = true
    var haptics = true
    var clear = 60
    var stepsCount = 16
    var onDrag: ((Float) -> Unit)? = null
    var onTouching: ((Boolean) -> Unit)? = null
    var onGone: (() -> Unit)? = null

    val pw get() = 52f * d * scaleF
    val ph get() = 152f * d * scaleF
    val labelH get() = 30f * d * scaleF
    val pad get() = 20f * d
    val glassMargin get() = 18f * d

    /** ukuran kotak pill pada layar (tanpa rotasi) */
    val boxW get() = if (horizontal) ph else pw
    val boxH get() = if (horizontal) pw else ph
    val viewW get() = boxW + 2f * pad
    val viewH get() = labelH + boxH + 2f * pad

    private val lvl = Sp(50f, 0.85f, 26f)   // skala 0..100 supaya tidak 'melompat' di akhir pegas
    private val appear = Sp(0f, 0.72f, 22f)
    private val press = Sp(0f, 0.55f, 24f)
    private val stretch = Sp(0f, 0.5f, 22f)
    private var muted = false
    private var exiting = false
    private var goneSent = false
    private var touching = false
    private var lastStep = -1
    private var lastT = 0L

    private var backdrop: Bitmap? = null
    private var glass: Bitmap? = null
    private var glassW = 0
    private var glassH = 0
    private var glassClear = -1
    private var agsl: Any? = null
    private var useAgsl = false

    private val capPath = Path()
    private val rectPath = Path()
    private val fillPath = Path()
    private val box = RectF()
    private val tmpRect = RectF()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(245, 255, 255, 255) }
    private val glassPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.BLACK }
    private val iconFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.9f; strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = try { resources.getFont(R.font.inter_semibold) } catch (_: Throwable) { Typeface.create("sans-serif-medium", Typeface.BOLD) }
    }
    private val bodyPath = Path()
    private val arc1 = RectF(9.4f - 4.2f, 9f - 4.2f, 9.4f + 4.2f, 9f + 4.2f)
    private val arc2 = RectF(9.4f - 7.4f, 9f - 7.4f, 9.4f + 7.4f, 9f + 7.4f)
    private val arc3 = RectF(9.4f - 10.6f, 9f - 10.6f, 9.4f + 10.6f, 9f + 10.6f)

    init {
        bodyPath.moveTo(0f, 5.8f); bodyPath.lineTo(4.4f, 5.8f); bodyPath.lineTo(9.4f, 1.0f)
        bodyPath.lineTo(9.4f, 17.0f); bodyPath.lineTo(4.4f, 12.2f); bodyPath.lineTo(0f, 12.2f); bodyPath.close()
        iconFill.pathEffect = android.graphics.CornerPathEffect(1.3f)
    }

    fun applyCfg(cfg: Cfg) {
        scaleF = cfg.volScale / 100f
        showLabel = cfg.volLabel
        touchable = cfg.volTouch
        haptics = cfg.haptic
        clear = cfg.volClear
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(ceil(viewW).toInt(), ceil(viewH).toInt())
    }

    fun setLevel(l: Float, mute: Boolean, instant: Boolean = false) {
        muted = mute
        val v = l.coerceIn(0f, 1f)
        if (instant) lvl.set(v * 100f) else if (!touching) lvl.tgt = v * 100f
        invalidate()
    }

    fun pulse() {
        if (touching) return
        press.v = max(press.v, 0.5f)
        press.tgt = 0f
        invalidate()
    }

    fun enter() {
        exiting = false
        goneSent = false
        appear.z = 0.72f; appear.w = 22f
        appear.tgt = 1f
        invalidate()
    }

    fun reenter() = enter()

    val isExiting get() = exiting

    fun exit() {
        exiting = true
        appear.z = 1f; appear.w = 26f
        appear.tgt = 0f
        invalidate()
    }

    fun setBackdrop(b: Bitmap?) {
        glass?.recycle(); glass = null
        agsl = null; useAgsl = false; glassW = 0
        backdrop?.recycle()
        var nb = b
        if (b != null && horizontal) {
            val m = Matrix()
            m.postRotate(-90f)
            nb = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
            if (nb !== b) b.recycle()
        }
        backdrop = nb
        invalidate()
    }

    /** pratinjau: tampil langsung tanpa animasi masuk */
    fun showStatic() {
        appear.set(1f)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        glass?.recycle(); glass = null
        backdrop?.recycle(); backdrop = null
        super.onDetachedFromWindow()
    }

    private fun ensureGlass() {
        val w = pw.roundToInt()
        val h = ph.roundToInt()
        val m = glassMargin.roundToInt()
        if ((glass != null || agsl != null) && glassW == w && glassH == h && glassClear == clear) return
        glass?.recycle(); glass = null
        agsl = null; useAgsl = false
        val bd = backdrop
        if (Build.VERSION.SDK_INT >= 33 && bd != null && bd.width == w + 2 * m && bd.height == h + 2 * m) {
            try {
                agsl = LiquidGlassShader(bd, w, h, m, clear, d)
                useAgsl = true
            } catch (_: Throwable) {
                agsl = null
            }
        }
        if (!useAgsl) glass = LiquidGlass.build(bd, w, h, m, d, clear)
        glassW = w; glassH = h; glassClear = clear
    }

    private fun drawIcon(c: Canvas, waves: Int, slash: Boolean, fillCol: Int) {
        iconFill.color = fillCol
        iconStroke.color = fillCol
        c.drawPath(bodyPath, iconFill)
        if (slash) {
            c.drawLine(2.0f, 1.5f, 19.0f, 16.5f, iconStroke)
            return
        }
        if (waves >= 1) c.drawArc(arc1, -42f, 84f, false, iconStroke)
        if (waves >= 2) c.drawArc(arc2, -42f, 84f, false, iconStroke)
        if (waves >= 3) c.drawArc(arc3, -42f, 84f, false, iconStroke)
    }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastT == 0L) 0.016f else ((now - lastT) / 1e9f).coerceIn(0.001f, 0.033f)
        lastT = now
        var busy = lvl.step(dt)
        if (appear.step(dt)) busy = true
        if (press.step(dt)) busy = true
        if (stretch.step(dt)) busy = true
        val ap = appear.v
        if (exiting && !busy && ap <= 0.002f && !goneSent) {
            goneSent = true
            post { onGone?.invoke() }
        }
        val alpha = ap.coerceIn(0f, 1f)
        if (alpha <= 0.002f) {
            if (busy) postInvalidateOnAnimation()
            return
        }
        ensureGlass()

        val bl = pad
        val bt = pad + labelH
        val cx = bl + boxW / 2f
        val cy = bt + boxH / 2f

        val layer = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (alpha * 255f).toInt())
        val sc = 0.84f + 0.16f * ap
        val slide = -(1f - ap) * 12f * d
        if (horizontal) c.translate(0f, slide) else c.translate(slide, 0f)
        c.scale(sc, sc, if (horizontal) cx else bl, cy)

        // judul
        if (showLabel) {
            labelPaint.textSize = 13f * d * scaleF
            labelPaint.setShadowLayer(2f * d, 0f, 0.5f * d, Color.argb(70, 0, 0, 0))
            c.drawText("Volume", bl + 3f * d * scaleF, bt - 10.5f * d * scaleF, labelPaint)
        }

        // pill (koordinat lokal vertikal; horizontal = diputar 90 derajat searah jarum jam)
        c.save()
        if (horizontal) c.rotate(90f, cx, cy)
        val L = cx - pw / 2f
        val T = cy - ph / 2f
        val R = L + pw
        val B = T + ph
        val r = pw / 2f
        val ps = 1f + 0.075f * press.v
        c.scale(ps, ps, cx, cy)
        val st = stretch.v.coerceIn(-1.2f, 1.2f)
        val sy = 1f + 0.10f * abs(st)
        val sx = 1f - 0.03f * abs(st)
        c.scale(sx, sy, cx, if (st > 0f) B else T)

        box.set(L, T, R, B)
        capPath.reset()
        capPath.addRoundRect(box, r, r, Path.Direction.CW)

        // bayangan sangat tipis di luar tepi
        for (i in 1..3) {
            haloPaint.strokeWidth = i * 1.4f * d
            haloPaint.alpha = (16 / i)
            tmpRect.set(box)
            tmpRect.inset(-i * 0.7f * d, -i * 0.7f * d)
            c.drawRoundRect(tmpRect, r + i * 0.7f * d, r + i * 0.7f * d, haloPaint)
        }

        val g = glass
        val m = glassMargin
        if (useAgsl && Build.VERSION.SDK_INT >= 33) {
            val sh = agsl as LiquidGlassShader
            c.save()
            c.translate(L - m, T - m)
            sh.draw(c, 1f + 0.35f * press.v.coerceIn(0f, 1.2f))
            c.restore()
        } else if (g != null) {
            tmpRect.set(L - m, T - m, R + m, B + m)
            c.drawBitmap(g, null, tmpRect, glassPaint)
        }

        // isi putih
        val fl = (lvl.v / 100f).coerceIn(0f, 1f)
        var hasFill = false
        if (fl > 0.003f) {
            rectPath.reset()
            rectPath.addRect(L - 2f, B - fl * ph, R + 2f, B + 2f, Path.Direction.CW)
            fillPath.set(capPath)
            hasFill = fillPath.op(rectPath, Path.Op.INTERSECT)
            if (hasFill) c.drawPath(fillPath, fillPaint)
        }

        // ikon speaker di tengah lingkaran bawah
        val waves = if (muted || lvl.tgt <= 0.1f) 0 else if (fl < 0.34f) 1 else if (fl < 0.67f) 2 else 3
        val slash = waves == 0
        val is0 = 22f * d * scaleF / 20f
        val icx = cx
        val icy = B - pw / 2f
        fun paintIcon(col: Int) {
            c.save()
            c.translate(icx, icy)
            if (horizontal) c.rotate(-90f)
            c.scale(is0, is0)
            c.translate(-10f, -9f)
            drawIcon(c, waves, slash, col)
            c.restore()
        }
        if (hasFill) {
            c.save(); c.clipPath(fillPath); paintIcon(Color.rgb(152, 152, 157)); c.restore()
            c.save(); c.clipOutPath(fillPath); paintIcon(Color.argb(235, 255, 255, 255)); c.restore()
        } else {
            paintIcon(Color.argb(235, 255, 255, 255))
        }

        c.restore()
        c.restoreToCount(layer)
        if (busy) postInvalidateOnAnimation()
    }

    private fun hit(x: Float, y: Float): Boolean {
        val m = 8f * d
        return x >= pad - m && x <= pad + boxW + m && y >= pad + labelH - m && y <= pad + labelH + boxH + m
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!touchable || appear.v < 0.5f) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!hit(e.x, e.y)) return false
                touching = true
                press.tgt = 1f
                onTouching?.invoke(true)
                drag(e.x, e.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (touching) drag(e.x, e.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (touching) {
                    touching = false
                    press.tgt = 0f
                    stretch.tgt = 0f
                    lastStep = -1
                    onTouching?.invoke(false)
                    invalidate()
                }
                return true
            }
        }
        return true
    }

    private fun drag(x: Float, y: Float) {
        val raw = if (horizontal) (x - pad) / boxW else (pad + labelH + boxH - y) / boxH
        val cl = raw.coerceIn(0f, 1f)
        lvl.tgt = cl * 100f
        stretch.tgt = ((raw - cl).coerceIn(-0.3f, 0.3f)) / 0.3f
        val step = (cl * stepsCount).roundToInt()
        if (step != lastStep) {
            if (lastStep != -1 && haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            lastStep = step
        }
        muted = cl <= 0.001f
        onDrag?.invoke(cl)
        invalidate()
    }
}

/** Mengatur jendela overlay, tombol volume, dan tangkapan layar untuk kaca. */
class VolumeHudController(
    private val svc: AccessibilityService,
    private val cfg: Cfg,
    private val wm: WindowManager
) {
    private val h = Handler(Looper.getMainLooper())
    private val d = svc.resources.displayMetrics.density
    private val am: AudioManager = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val pm: PowerManager = svc.getSystemService(Context.POWER_SERVICE) as PowerManager

    private var view: VolumeHudView? = null
    private var entered = false
    private var touching = false
    private var consumed = false
    private var rcv: BroadcastReceiver? = null

    private val hideRun = Runnable {
        if (touching) scheduleHide() else view?.exit()
    }

    fun register() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (!cfg.volume || touching || !pm.isInteractive) return
                val t = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                if (t != stream()) return
                showCurrent(false)
            }
        }
        rcv = r
        val f = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
        else svc.registerReceiver(r, f)
    }

    fun destroy() {
        h.removeCallbacksAndMessages(null)
        runCatching { rcv?.let { svc.unregisterReceiver(it) } }
        rcv = null
        remove()
    }

    fun remove() {
        h.removeCallbacks(hideRun)
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        entered = false
        touching = false
    }

    private fun stream(): Int {
        val m = am.mode
        return if (m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION)
            AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC
    }

    /** dipanggil dari AccessibilityService.onKeyEvent; true = tombol dikonsumsi (panel bawaan tidak muncul) */
    fun onKey(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (e.action == KeyEvent.ACTION_UP) {
            val was = consumed
            consumed = false
            return was
        }
        if (!cfg.volume || !pm.isInteractive) return false
        if (am.mode == AudioManager.MODE_RINGTONE) return false
        if (am.isVolumeFixed) return false
        consumed = true
        val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try {
            am.adjustStreamVolume(stream(), dir, 0)
        } catch (_: Throwable) {
            consumed = false
            return false
        }
        showCurrent(false)
        return true
    }

    fun demo() = showCurrent(true)

    /** dipakai AssistiveTouch: ubah volume lalu tampilkan HUD */
    fun adjust(up: Boolean) {
        try {
            am.adjustStreamVolume(stream(), if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        } catch (_: Throwable) {
        }
        showCurrent(true)
    }

    private fun showCurrent(force: Boolean) {
        val s = stream()
        val max = max(1, am.getStreamMaxVolume(s))
        val v = am.getStreamVolume(s)
        show(v / max.toFloat(), v == 0, max, force)
    }

    private fun scheduleHide() {
        h.removeCallbacks(hideRun)
        h.postDelayed(hideRun, 2200)
    }

    private fun show(level: Float, muted: Boolean, steps: Int, force: Boolean) {
        if (!cfg.volume && !force) return
        val v = view
        if (v != null) {
            v.stepsCount = steps
            v.setLevel(level, muted)
            if (entered) {
                if (v.isExiting) v.reenter()
                v.pulse()
                scheduleHide()
            }
            return
        }
        create(level, muted, steps)
    }

    private fun screen(): Rect {
        return if (Build.VERSION.SDK_INT >= 30) {
            Rect(wm.currentWindowMetrics.bounds)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun create(level: Float, muted: Boolean, steps: Int) {
        val scr = screen()
        val land = scr.width() > scr.height()
        val v = VolumeHudView(svc)
        v.applyCfg(cfg)
        v.horizontal = land
        v.stepsCount = steps
        v.setLevel(level, muted, true)
        v.onTouching = { t -> touching = t; if (!t) scheduleHide() }
        v.onDrag = { f -> setFromDrag(f, steps) }
        v.onGone = { if (view === v) remove() }

        val vw = ceil(v.viewW).toInt()
        val vh = ceil(v.viewH).toInt()
        val x: Int
        var y: Int
        if (!land) {
            x = (cfg.volX * d - v.pad).toInt()
            val cy = scr.height() * cfg.volY / 100f
            y = (cy - v.ph / 2f - v.labelH - v.pad).toInt()
            val minY = (24f * d - v.pad - v.labelH).toInt()
            val maxY = (scr.height() - 24f * d - v.ph - v.labelH - v.pad).toInt()
            y = y.coerceIn(minY, max(minY, maxY))
        } else {
            x = ((scr.width() - v.ph) / 2f - v.pad).toInt()
            y = (14f * d - v.pad - v.labelH).toInt()
        }

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (!cfg.volTouch) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val lp = WindowManager.LayoutParams(
            vw, vh, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.x = x
        lp.y = y
        lp.layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        try {
            wm.addView(v, lp)
        } catch (_: Throwable) {
            return
        }
        view = v
        entered = false

        val m = v.glassMargin.roundToInt()
        val left = (x + v.pad).roundToInt() - m
        val top = (y + v.pad + v.labelH).roundToInt() - m
        val bw = v.boxW.roundToInt() + 2 * m
        val bh = v.boxH.roundToInt() + 2 * m
        capture(Rect(left, top, left + bw, top + bh), bw, bh) { bmp ->
            if (view === v && !entered) {
                v.setBackdrop(bmp)
                entered = true
                v.enter()
                scheduleHide()
            } else bmp?.recycle()
        }
    }

    private fun setFromDrag(f: Float, steps: Int) {
        val s = stream()
        val max = max(1, am.getStreamMaxVolume(s))
        val idx = (f * max).roundToInt().coerceIn(0, max)
        try {
            if (am.getStreamVolume(s) != idx) am.setStreamVolume(s, idx, 0)
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------------ tangkapan layar untuk kaca

    private fun capture(region: Rect, bw: Int, bh: Int, done: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30 || !cfg.volReal) {
            done(null)
            return
        }
        var fin = false
        fun fire(b: Bitmap?) {
            if (fin) { b?.recycle(); return }
            fin = true
            done(b)
        }
        h.postDelayed({ fire(null) }, 240)
        shoot(region, bw, bh) { fire(it) }
    }

    @TargetApi(30)
    private fun shoot(region: Rect, bw: Int, bh: Int, cb: (Bitmap?) -> Unit) {
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    var out: Bitmap? = null
                    try {
                        val hb = r.hardwareBuffer
                        val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                        if (hw != null) {
                            val full = hw.copy(Bitmap.Config.ARGB_8888, false)
                            hw.recycle()
                            if (full != null) {
                                out = cropExtend(full, region, bw, bh)
                                full.recycle()
                            }
                        }
                        hb.close()
                    } catch (_: Throwable) {
                    }
                    cb(out)
                }

                override fun onFailure(errorCode: Int) {
                    cb(null)
                }
            })
        } catch (_: Throwable) {
            cb(null)
        }
    }

    /** potong area layar; bagian di luar layar diisi dengan menyalin piksel tepi */
    private fun cropExtend(full: Bitmap, rg: Rect, bw: Int, bh: Int): Bitmap? {
        val sx = rg.left.coerceIn(0, full.width - 1)
        val sy = rg.top.coerceIn(0, full.height - 1)
        val ex = (rg.left + bw).coerceIn(sx + 1, full.width)
        val ey = (rg.top + bh).coerceIn(sy + 1, full.height)
        val tmp = Bitmap.createBitmap(full, sx, sy, ex - sx, ey - sy)
        val out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        val dx = sx - rg.left
        val dy = sy - rg.top
        c.drawBitmap(tmp, dx.toFloat(), dy.toFloat(), p)
        if (dx > 0) c.drawBitmap(tmp, Rect(0, 0, 1, tmp.height), Rect(0, dy, dx, dy + tmp.height), p)
        val rx = dx + tmp.width
        if (rx < bw) c.drawBitmap(tmp, Rect(tmp.width - 1, 0, tmp.width, tmp.height), Rect(rx, dy, bw, dy + tmp.height), p)
        if (tmp !== full) tmp.recycle()
        if (dy > 0 || dy + ey - sy < bh) {
            val snap = out.copy(Bitmap.Config.ARGB_8888, false)
            if (snap != null) {
                if (dy > 0) c.drawBitmap(snap, Rect(0, dy, bw, dy + 1), Rect(0, 0, bw, dy), p)
                val by = dy + (ey - sy)
                if (by < bh) c.drawBitmap(snap, Rect(0, by - 1, bw, by), Rect(0, by, bw, bh), p)
                snap.recycle()
            }
        }
        return out
    }
}
