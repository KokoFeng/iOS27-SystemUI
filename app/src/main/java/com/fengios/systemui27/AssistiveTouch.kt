package com.fengios.systemui27

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Tombol AssistiveTouch: kotak gelap tembus pandang berisi tiga lingkaran. */
class AssistiveButtonView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    val size get() = (58f * d).toInt()
    var onTap: (() -> Unit)? = null
    var onDown: (() -> Unit)? = null
    var onDrag: ((Float, Float) -> Unit)? = null
    var onEnd: ((Boolean) -> Unit)? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var dx0 = 0f
    private var dy0 = 0f
    private var moved = false
    private var pressed = false

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(size, size)

    private var art: Bitmap? = null

    override fun onDraw(c: Canvas) {
        val s = 58f * d
        val sc = if (pressed) 0.94f else 1f
        c.scale(sc, sc, s / 2f, s / 2f)
        var b = art
        if (b == null) {
            b = try { BitmapFactory.decodeResource(resources, R.drawable.ic_assistive_touch) } catch (_: Throwable) { null }
            art = b
        }
        if (b != null) {
            c.drawBitmap(b, null, RectF(0f, 0f, s, s), p)
            return
        }
        p.color = Color.argb(150, 62, 62, 66)
        c.drawRoundRect(RectF(0f, 0f, s, s), 17f * d, 17f * d, p)
        p.color = Color.argb(150, 196, 196, 202)
        c.drawCircle(s / 2f, s / 2f, 22f * d, p)
        p.color = Color.argb(215, 66, 66, 72)
        c.drawCircle(s / 2f, s / 2f, 17.5f * d, p)
        p.color = Color.argb(245, 214, 214, 220)
        c.drawCircle(s / 2f, s / 2f, 12f * d, p)
    }

    override fun onDetachedFromWindow() {
        art?.recycle(); art = null
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx0 = e.rawX; dy0 = e.rawY; moved = false
                pressed = true; invalidate()
                onDown?.invoke()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - dx0
                val dy = e.rawY - dy0
                if (!moved && abs(dx) + abs(dy) > 10f * d) moved = true
                if (moved) onDrag?.invoke(dx, dy)
            }
            MotionEvent.ACTION_UP -> {
                pressed = false; invalidate()
                if (moved) onEnd?.invoke(true) else { onTap?.invoke(); onEnd?.invoke(false) }
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false; invalidate(); onEnd?.invoke(moved)
            }
        }
        return true
    }
}

class ATItem(val id: Int, val label: String, val r: Int, val c: Int, val keepOpen: Boolean, val act: () -> Unit)

/** Panel menu AssistiveTouch (grid 3x3) dengan ikon yang digambar sendiri. */
class AssistiveMenuView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    var items: List<ATItem> = emptyList()
    var showBack = false
    var onBack: (() -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var onGone: (() -> Unit)? = null
    var originX = 0f
    var originY = 0f

    private val ap = Sp(0f, 0.8f, 24f)
    private val sw = Sp(1f, 0.85f, 30f)
    private var exiting = false
    private var goneSent = false
    private var lastT = 0L
    private var down = -2
    private val bmps = HashMap<Int, Bitmap?>()
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun resFor(id: Int): Int = when (id) {
        0 -> R.drawable.ic_a_notification
        1 -> R.drawable.ic_a_divice
        2 -> R.drawable.ic_a_star
        4 -> R.drawable.ic_a_home
        5 -> R.drawable.ic_a_controlcenter
        6 -> R.drawable.ic_a_lock
        7 -> R.drawable.ic_a_lock_rotate_off
        19 -> R.drawable.ic_a_lock_rotate_on
        8 -> R.drawable.ic_a_volume_up
        9 -> R.drawable.ic_a_volume_down
        10 -> R.drawable.ic_a_sound_off
        11 -> R.drawable.ic_a_sound_on
        14 -> R.drawable.ic_a_recent
        15 -> R.drawable.ic_a_screenshot
        17 -> R.drawable.ic_a_power
        18 -> R.drawable.ic_a_back
        else -> 0
    }

    private fun bmp(id: Int): Bitmap? {
        if (bmps.containsKey(id)) return bmps[id]
        val r = resFor(id)
        val b = if (r == 0) null else try { BitmapFactory.decodeResource(resources, r) } catch (_: Throwable) { null }
        bmps[id] = b
        return b
    }

    override fun onDetachedFromWindow() {
        bmps.values.forEach { it?.recycle() }
        bmps.clear()
        super.onDetachedFromWindow()
    }

    private val pw get() = 288f * d
    private val ph get() = 252f * d
    private val cw get() = 96f * d
    private val ch get() = 84f * d

    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(244, 38, 38, 41) }
    private val hl = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(38, 255, 255, 255) }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val s = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(38, 38, 41) }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER
        typeface = try { resources.getFont(R.font.inter_semibold) } catch (_: Throwable) { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    }

    fun enter() { exiting = false; goneSent = false; ap.z = 0.8f; ap.w = 24f; ap.tgt = 1f; invalidate() }
    fun exit() { exiting = true; ap.z = 1f; ap.w = 30f; ap.tgt = 0f; invalidate() }
    fun swapIn() { sw.v = 0f; sw.vel = 0f; sw.tgt = 1f; invalidate() }

    private fun cellAt(x: Float, y: Float): Int {
        val l = (width - pw) / 2f
        val t = (height - ph) / 2f
        if (x < l || x > l + pw || y < t || y > t + ph) return -1
        val c = ((x - l) / cw).toInt().coerceIn(0, 2)
        val r = ((y - t) / ch).toInt().coerceIn(0, 2)
        return r * 3 + c
    }

    private fun itemAt(cell: Int): ATItem? = items.firstOrNull { it.r * 3 + it.c == cell }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { down = cellAt(e.x, e.y); invalidate() }
            MotionEvent.ACTION_MOVE -> { if (cellAt(e.x, e.y) != down) { down = -2; invalidate() } }
            MotionEvent.ACTION_UP -> {
                val cell = cellAt(e.x, e.y)
                if (cell == -1) onClose?.invoke()
                else if (cell == down) {
                    if (showBack && cell == 4) onBack?.invoke()
                    else itemAt(cell)?.let { it.act() }
                }
                down = -2; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { down = -2; invalidate() }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastT == 0L) 0.016f else ((now - lastT) / 1e9f).coerceIn(0.001f, 0.033f)
        lastT = now
        var busy = ap.step(dt)
        if (sw.step(dt)) busy = true
        val a = ap.v
        if (exiting && !busy && a <= 0.002f && !goneSent) { goneSent = true; post { onGone?.invoke() } }
        val al = a.coerceIn(0f, 1f)
        if (al <= 0.002f) { if (busy) postInvalidateOnAnimation(); return }

        val l = (width - pw) / 2f
        val t = (height - ph) / 2f
        val cx = width / 2f
        val cy = height / 2f
        val layer = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (al * 255f).toInt())
        val sc = 0.12f + 0.88f * a
        val ox = originX + (cx - originX) * a
        val oy = originY + (cy - originY) * a
        c.translate(ox - cx, oy - cy)
        c.scale(sc, sc, cx, cy)
        c.drawRoundRect(RectF(l, t, l + pw, t + ph), 26f * d, 26f * d, panel)

        val cs = sw.v.coerceIn(0f, 1.1f)
        c.save()
        c.scale(0.94f + 0.06f * cs, 0.94f + 0.06f * cs, cx, cy)
        val ca = (cs.coerceIn(0f, 1f) * 255f).toInt()
        val layer2 = c.saveLayerAlpha(l, t, l + pw, t + ph, ca)
        if (showBack) {
            val bx = l + cw * 1.5f
            val by = t + ch * 1.5f
            if (down == 4) c.drawRoundRect(RectF(l + cw, t + ch, l + cw * 2, t + ch * 2), 16f * d, 16f * d, hl)
            drawIcon(c, 13, bx, by - 4f * d)
        }
        for (it in items) {
            val x0 = l + it.c * cw
            val y0 = t + it.r * ch
            if (down == it.r * 3 + it.c) c.drawRoundRect(RectF(x0 + 4f * d, y0 + 3f * d, x0 + cw - 4f * d, y0 + ch - 3f * d), 16f * d, 16f * d, hl)
            drawIcon(c, it.id, x0 + cw / 2f, y0 + 29f * d)
            tp.textSize = 12.5f * d
            val lines = it.label.split("\n")
            for ((i, ln) in lines.withIndex()) c.drawText(ln, x0 + cw / 2f, y0 + 59f * d + i * 14.5f * d, tp)
        }
        c.restoreToCount(layer2)
        c.restore()
        c.restoreToCount(layer)
        if (busy) postInvalidateOnAnimation()
    }

    // ------------------------------------------------------------------ ikon

    private fun speaker(c: Canvas, k: Float, waves: Int) {
        val pth = Path()
        pth.moveTo(-14f * k, -4f * k); pth.lineTo(-8f * k, -4f * k); pth.lineTo(-1f * k, -11f * k)
        pth.lineTo(-1f * k, 11f * k); pth.lineTo(-8f * k, 4f * k); pth.lineTo(-14f * k, 4f * k); pth.close()
        c.drawPath(pth, f)
        s.strokeWidth = 2.2f * k
        for (i in 1..waves) {
            val r = (5f + i * 5f) * k
            c.drawArc(RectF(-1f * k - r, -r, -1f * k + r, r), -42f, 84f, false, s)
        }
    }

    private fun drawIcon(c: Canvas, id: Int, x: Float, y: Float) {
        val k = d
        val bm = bmp(id)
        if (bm != null) {
            val half = 18f * k
            c.drawBitmap(bm, null, RectF(x - half, y - half, x + half, y + half), bp)
            return
        }
        c.save()
        c.translate(x, y)
        s.strokeWidth = 2.4f * k
        when (id) {
            0 -> { // lonceng + titik
                val b = Path()
                b.moveTo(0f, -13f * k)
                b.cubicTo(-9f * k, -13f * k, -10f * k, -4f * k, -10f * k, 2f * k)
                b.lineTo(-10f * k, 6f * k); b.lineTo(-14f * k, 10f * k); b.lineTo(14f * k, 10f * k)
                b.lineTo(10f * k, 6f * k); b.lineTo(10f * k, 2f * k)
                b.cubicTo(10f * k, -4f * k, 9f * k, -13f * k, 0f, -13f * k); b.close()
                c.drawPath(b, f)
                c.drawCircle(0f, 14f * k, 3.2f * k, f)
                c.drawCircle(10f * k, -11f * k, 5.2f * k, dark)
                c.drawCircle(10f * k, -11f * k, 3.6f * k, f)
            }
            1 -> { // perangkat
                s.strokeWidth = 2f * k
                c.drawRoundRect(RectF(-9.5f * k, -17f * k, 9.5f * k, 17f * k), 4.5f * k, 4.5f * k, s)
                c.drawRoundRect(RectF(-3.5f * k, -14.5f * k, 3.5f * k, -12.5f * k), 1f * k, 1f * k, f)
            }
            2 -> { // bintang
                val st = Path()
                for (i in 0 until 10) {
                    val rr = if (i % 2 == 0) 16f * k else 6.6f * k
                    val an = (-90.0 + i * 36.0) * Math.PI / 180.0
                    val px = (rr * cos(an)).toFloat()
                    val py = (rr * sin(an)).toFloat()
                    if (i == 0) st.moveTo(px, py) else st.lineTo(px, py)
                }
                st.close()
                c.drawPath(st, f)
            }
            3 -> { // Siri
                s.strokeWidth = 2.4f * k
                c.drawCircle(0f, 0f, 16f * k, s)
                f.alpha = 220
                c.drawCircle(0f, 0f, 11.5f * k, f)
                f.alpha = 255
                dark.alpha = 255
                c.drawCircle(-3f * k, 3f * k, 5.5f * k, dark)
            }
            4 -> { // Home
                s.strokeWidth = 2.2f * k
                c.drawCircle(0f, 0f, 16f * k, s)
                s.alpha = 120
                c.drawCircle(0f, 0f, 12.5f * k, s)
                s.alpha = 255
                c.drawCircle(0f, 0f, 8.5f * k, f)
            }
            5 -> { // Control Centre
                f.alpha = 90
                c.drawRoundRect(RectF(-16f * k, -14f * k, 16f * k, -2f * k), 6f * k, 6f * k, f)
                f.alpha = 255
                c.drawCircle(-10f * k, -8f * k, 4.6f * k, f)
                c.drawRoundRect(RectF(-16f * k, 2f * k, 16f * k, 14f * k), 6f * k, 6f * k, f)
                c.drawCircle(10f * k, 8f * k, 4.6f * k, dark)
            }
            6 -> { // kunci
                c.drawRoundRect(RectF(-11f * k, -2f * k, 11f * k, 14f * k), 3f * k, 3f * k, f)
                s.strokeWidth = 3f * k
                c.drawArc(RectF(-7.5f * k, -15f * k, 7.5f * k, 1f * k), 180f, 180f, false, s)
                c.drawLine(-7.5f * k, -7f * k, -7.5f * k, -2f * k, s)
                c.drawLine(7.5f * k, -7f * k, 7.5f * k, -2f * k, s)
            }
            7 -> { // rotasi
                s.strokeWidth = 2.6f * k
                c.drawArc(RectF(-13f * k, -13f * k, 13f * k, 13f * k), -60f, 300f, false, s)
                val ar = Path()
                ar.moveTo(5f * k, -19f * k); ar.lineTo(13f * k, -12f * k); ar.lineTo(3f * k, -9f * k); ar.close()
                c.drawPath(ar, f)
            }
            8 -> { c.translate(-2f * k, 0f); speaker(c, k, 3) }
            9 -> { c.translate(-2f * k, 0f); speaker(c, k, 1) }
            10, 11 -> { // lonceng (11) / lonceng dicoret (10)
                val b = Path()
                b.moveTo(0f, -14f * k)
                b.cubicTo(-9f * k, -14f * k, -10f * k, -5f * k, -10f * k, 1f * k)
                b.lineTo(-10f * k, 5f * k); b.lineTo(-14f * k, 9f * k); b.lineTo(14f * k, 9f * k)
                b.lineTo(10f * k, 5f * k); b.lineTo(10f * k, 1f * k)
                b.cubicTo(10f * k, -5f * k, 9f * k, -14f * k, 0f, -14f * k); b.close()
                c.drawPath(b, f)
                c.drawCircle(0f, 13f * k, 3.2f * k, f)
                if (id == 10) {
                    s.color = dark.color; s.strokeWidth = 6f * k
                    c.drawLine(-14f * k, -13f * k, 14f * k, 15f * k, s)
                    s.color = Color.WHITE; s.strokeWidth = 2.6f * k
                    c.drawLine(-14f * k, -13f * k, 14f * k, 15f * k, s)
                }
            }
            12 -> for (i in -1..1) c.drawCircle(i * 11f * k, 0f, 3.6f * k, f)
            13 -> { // panah kembali
                s.strokeWidth = 2.6f * k
                c.drawLine(14f * k, 0f, -14f * k, 0f, s)
                c.drawLine(-14f * k, 0f, -6f * k, -8f * k, s)
                c.drawLine(-14f * k, 0f, -6f * k, 8f * k, s)
            }
            14 -> { // app switcher
                s.strokeWidth = 2f * k
                c.drawRoundRect(RectF(-8.5f * k, -16f * k, 8.5f * k, 16f * k), 4f * k, 4f * k, s)
                s.alpha = 140
                c.drawLine(-13f * k, -11f * k, -13f * k, 11f * k, s)
                c.drawLine(13f * k, -11f * k, 13f * k, 11f * k, s)
                s.alpha = 255
            }
            15 -> { // screenshot
                s.strokeWidth = 2f * k
                c.drawRoundRect(RectF(-9.5f * k, -17f * k, 9.5f * k, 17f * k), 4.5f * k, 4.5f * k, s)
                c.drawRoundRect(RectF(-4.5f * k, -5f * k, 4.5f * k, 4f * k), 2f * k, 2f * k, s)
            }
            16 -> { // SOS
                c.drawCircle(0f, 0f, 17f * k, f)
                tp.color = Color.rgb(38, 38, 41); tp.textSize = 11.5f * k
                c.drawText("SOS", 0f, 4.2f * k, tp)
                tp.color = Color.WHITE
            }
            17 -> { // daya
                s.strokeWidth = 2.6f * k
                c.drawArc(RectF(-12f * k, -12f * k, 12f * k, 12f * k), -55f, 290f, false, s)
                c.drawLine(0f, -15f * k, 0f, -3f * k, s)
            }
            18 -> { // back (segitiga dalam lingkaran)
                c.drawCircle(0f, 0f, 16f * k, f)
                val tr = Path()
                tr.moveTo(-6f * k, 0f); tr.lineTo(5f * k, -7f * k); tr.lineTo(5f * k, 7f * k); tr.close()
                c.drawPath(tr, dark)
            }
        }
        c.restore()
    }
}

/** Mengatur tombol, menu, halaman, dan aksi AssistiveTouch. */
class AssistiveTouchController(
    private val svc: AccessibilityService,
    private val cfg: Cfg,
    private val wm: WindowManager,
    private val vol: VolumeHudController
) {
    private val h = Handler(Looper.getMainLooper())
    private val d = svc.resources.displayMetrics.density
    private val am: AudioManager = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var btn: AssistiveButtonView? = null
    private var blp: WindowManager.LayoutParams? = null
    private var menu: AssistiveMenuView? = null
    private var mlp: WindowManager.LayoutParams? = null
    private var page = "root"
    private var startX = 0
    private var startY = 0
    private var snapAnim: ValueAnimator? = null

    private val idleRun = Runnable { btn?.animate()?.alpha(cfg.atIdle / 100f)?.setDuration(300)?.start() }

    private fun screen(): Rect {
        return if (Build.VERSION.SDK_INT >= 30) Rect(wm.currentWindowMetrics.bounds)
        else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun overlayFlags() = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

    private fun cutout() =
        if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES

    fun ensure() {
        if (!cfg.atouch) { remove(); return }
        if (btn == null) create() else place(false)
        scheduleIdle()
    }

    fun remove() {
        h.removeCallbacksAndMessages(null)
        snapAnim?.cancel()
        menu?.let { runCatching { wm.removeView(it) } }
        menu = null
        btn?.let { runCatching { wm.removeView(it) } }
        btn = null; blp = null
    }

    private fun create() {
        val v = AssistiveButtonView(svc)
        val sz = v.size
        val lp = WindowManager.LayoutParams(sz, sz, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, overlayFlags(), PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.layoutInDisplayCutoutMode = cutout()
        blp = lp
        v.onDown = { h.removeCallbacks(idleRun); snapAnim?.cancel(); v.animate().alpha(1f).setDuration(120).start(); startX = lp.x; startY = lp.y }
        v.onDrag = { dx, dy -> moveTo(startX + dx.toInt(), startY + dy.toInt()) }
        v.onEnd = { moved -> if (moved) snap() else scheduleIdle() }
        v.onTap = { openMenu() }
        btn = v
        place(true)
        try { wm.addView(v, lp) } catch (_: Throwable) { btn = null; blp = null }
    }

    private fun place(initial: Boolean) {
        if (snapAnim?.isRunning == true) return
        val lp = blp ?: return
        val v = btn ?: return
        val scr = screen()
        val sz = v.size
        val mg = (4f * d).toInt()
        lp.x = if (cfg.atSide == 0) mg else scr.width() - sz - mg
        val cy = scr.height() * cfg.atY / 100f
        lp.y = (cy - sz / 2f).toInt().coerceIn((24f * d).toInt(), max((24f * d).toInt(), scr.height() - sz - (24f * d).toInt()))
        if (!initial) runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun moveTo(x: Int, y: Int) {
        val lp = blp ?: return
        val v = btn ?: return
        val scr = screen()
        lp.x = x.coerceIn(0, scr.width() - v.size)
        lp.y = y.coerceIn(0, scr.height() - v.size)
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun snap() {
        val lp = blp ?: return
        val v = btn ?: return
        val scr = screen()
        val mg = (4f * d).toInt()
        val left = lp.x + v.size / 2 < scr.width() / 2
        val tx = if (left) mg else scr.width() - v.size - mg
        cfg.put("atSide", if (left) 0 else 1)
        cfg.put("atY", ((lp.y + v.size / 2f) * 100f / scr.height()).toInt().coerceIn(5, 95))
        val x0 = lp.x
        snapAnim?.cancel()
        snapAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                lp.x = (x0 + (tx - x0) * (it.animatedValue as Float)).toInt()
                runCatching { wm.updateViewLayout(v, lp) }
            }
            start()
        }
        scheduleIdle()
    }

    private fun scheduleIdle() {
        h.removeCallbacks(idleRun)
        h.postDelayed(idleRun, 2500)
    }

    // ------------------------------------------------------------------ menu

    private fun openMenu() {
        if (menu != null) return
        val b = btn ?: return
        val blpv = blp ?: return
        val m = AssistiveMenuView(svc)
        m.originX = blpv.x + b.size / 2f
        m.originY = blpv.y + b.size / 2f
        m.onClose = { closeMenu() }
        m.onGone = { dropMenu() }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, overlayFlags(), PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.layoutInDisplayCutoutMode = cutout()
        mlp = lp
        try { wm.addView(m, lp) } catch (_: Throwable) { return }
        menu = m
        b.visibility = View.INVISIBLE
        setPage("root", false)
        m.enter()
    }

    private fun closeMenu() {
        menu?.exit()
    }

    private fun dropMenu() {
        menu?.let { runCatching { wm.removeView(it) } }
        menu = null
        btn?.let { it.visibility = View.VISIBLE; it.alpha = 1f }
        scheduleIdle()
    }

    private fun setPage(p: String, animate: Boolean) {
        val m = menu ?: return
        page = p
        m.items = itemsFor(p)
        m.showBack = p != "root"
        m.onBack = { setPage(if (p == "more") "device" else "root", true) }
        if (animate) m.swapIn() else m.invalidate()
    }

    private fun itemsFor(p: String): List<ATItem> {
        val l = ArrayList<ATItem>()
        fun go(id: Int, label: String, r: Int, c: Int, a: () -> Unit) { l.add(ATItem(id, label, r, c, false, a)) }
        fun keep(id: Int, label: String, r: Int, c: Int, a: () -> Unit) { l.add(ATItem(id, label, r, c, true, a)) }
        fun global(id: Int, label: String, r: Int, c: Int, g: Int) = go(id, label, r, c) { closeMenu(); h.postDelayed({ svc.performGlobalAction(g) }, 120) }
        when (p) {
            "root" -> {
                global(0, "Notification\\nCentre".replace("\\n", "\n"), 0, 1, AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                go(2, "Custom", 1, 0) { setPage("custom", true) }
                go(1, "Device", 1, 2) { setPage("device", true) }
                go(3, "Siri", 2, 0) { closeMenu(); h.postDelayed({ siri() }, 120) }
                global(4, "Home", 2, 1, AccessibilityService.GLOBAL_ACTION_HOME)
                global(5, "Control\nCentre", 2, 2, AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            }
            "device" -> {
                global(6, "Lock\nScreen", 0, 1, AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                go(if (rotateOn()) 7 else 19, "Rotate\nScreen", 0, 2) { closeMenu(); h.postDelayed({ rotate() }, 120) }
                keep(8, "Volume\nUp", 1, 0) { vol.adjust(true) }
                val silent = am.ringerMode != AudioManager.RINGER_MODE_NORMAL
                keep(if (silent) 11 else 10, if (silent) "Unmute" else "Mute", 1, 2) { toggleMute(); setPage("device", false) }
                keep(9, "Volume\nDown", 2, 1) { vol.adjust(false) }
                go(12, "More", 2, 2) { setPage("more", true) }
            }
            "more" -> {
                global(14, "App\nSwitcher", 0, 0, AccessibilityService.GLOBAL_ACTION_RECENTS)
                global(15, "Screenshot", 0, 1, AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                go(16, "SOS", 0, 2) { closeMenu(); h.postDelayed({ sos() }, 120) }
                global(18, "Back", 1, 0, AccessibilityService.GLOBAL_ACTION_BACK)
                global(17, "Restart", 1, 2, AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            }
            else -> { // custom
                global(18, "Back", 0, 1, AccessibilityService.GLOBAL_ACTION_BACK)
                global(15, "Screenshot", 1, 0, AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                global(17, "Power\nMenu", 1, 2, AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            }
        }
        return l
    }

    // ------------------------------------------------------------------ aksi

    private fun toggleMute() {
        try {
            am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) AudioManager.RINGER_MODE_VIBRATE
            else AudioManager.RINGER_MODE_NORMAL
        } catch (_: Throwable) {
        }
    }

    private fun launch(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { svc.startActivity(i) } catch (_: Throwable) {}
    }

    private fun siri() {
        try {
            svc.startActivity(Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            launch(Intent(Intent.ACTION_ASSIST))
        }
    }

    private fun sos() {
        launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")))
    }

    private fun rotateOn(): Boolean = try {
        Settings.System.getInt(svc.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 1
    } catch (_: Throwable) { true }

    private fun rotate() {
        try {
            if (Settings.System.canWrite(svc)) {
                val cur = Settings.System.getInt(svc.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
                Settings.System.putInt(svc.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (cur == 1) 0 else 1)
            } else {
                launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + svc.packageName)))
            }
        } catch (_: Throwable) {
        }
    }
}
