package com.fengios.systemui27

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Layar panggilan penuh gaya iOS: masuk (geser untuk menjawab) dan berlangsung (tombol kaca + Akhiri).
 * Tombol Kembali (gesture / tombol bawah) = tolak / akhiri panggilan. Wallpaper bisa diganti.
 */
class CallScreenView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density

    var incoming = true
    var title = ""
    var sub = ""
    var art: Bitmap? = null
    var bg: Bitmap? = null
    var accent = Color.parseColor("#30D158")
    var counter: () -> Long = { 0L }
    var speakerOn = false
    var muteOn = false

    var onAnswer: (() -> Unit)? = null
    var onEnd: (() -> Unit)? = null
    var onSpeaker: (() -> Unit)? = null
    var onMute: (() -> Unit)? = null
    var onApp: (() -> Unit)? = null
    var onMinimize: (() -> Unit)? = null
    var onGone: (() -> Unit)? = null

    private val ap = Sp(0f, 0.9f, 22f)
    private val knob = Sp(0f, 0.7f, 26f)       // 0..100 (persen jalur geser)
    private var exiting = false
    private var goneSent = false
    private var lastT = 0L
    private var dragging = false
    private var dragDx = 0f
    private var downBtn = -1

    private val font: Typeface = try { resources.getFont(R.font.inter_semibold) } catch (_: Throwable) { Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ip = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val icons = HashMap<Int, Bitmap?>()
    private val rf = RectF()

    // area sentuh
    private val knobR = RectF()
    private val trackR = RectF()
    private val btnR = Array(4) { RectF() }   // 0 speaker, 1 mute, 2 app, 3 akhiri
    private val headR = RectF()

    fun enter() { exiting = false; goneSent = false; ap.z = 0.9f; ap.w = 22f; ap.tgt = 1f; invalidate() }
    fun exit() { exiting = true; ap.z = 1f; ap.w = 28f; ap.tgt = 0f; invalidate() }

    private fun icon(id: Int): Bitmap? =
        icons.getOrPut(id) { try { BitmapFactory.decodeResource(resources, id) } catch (_: Throwable) { null } }

    override fun onDetachedFromWindow() {
        icons.values.forEach { it?.recycle() }
        icons.clear()
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) onEnd?.invoke()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    private fun drawIcon(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, col: Int?, a: Float = 1f, rot: Float = 0f) {
        val bm = icon(id) ?: return
        val k = size / max(bm.width, bm.height).toFloat()
        c.save()
        c.translate(cx, cy)
        if (rot != 0f) c.rotate(rot)
        c.scale(k, k)
        ip.colorFilter = if (col != null) PorterDuffColorFilter(col, PorterDuff.Mode.SRC_IN) else null
        ip.alpha = (255f * a.coerceIn(0f, 1f)).toInt()
        c.drawBitmap(bm, -bm.width / 2f, -bm.height / 2f, ip)
        ip.colorFilter = null; ip.alpha = 255
        c.restore()
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, col: Int, a: Float, align: Paint.Align = Paint.Align.CENTER, bold: Boolean = false) {
        tp.textSize = size
        tp.textAlign = align
        tp.isFakeBoldText = bold
        tp.color = col
        tp.alpha = (Color.alpha(col) * a.coerceIn(0f, 1f)).toInt()
        c.drawText(Lang.tr(s), x, y, tp)
        tp.isFakeBoldText = false
    }

    private fun wrap(s: String, size: Float, maxW: Float, maxLines: Int): List<String> {
        tp.textSize = size
        val words = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return listOf("")
        val out = ArrayList<String>()
        var cur = ""
        for (w in words) {
            val t = if (cur.isEmpty()) w else "$cur $w"
            if (tp.measureText(t) <= maxW || cur.isEmpty()) cur = t else { out.add(cur); cur = w }
        }
        if (cur.isNotEmpty()) out.add(cur)
        if (out.size > maxLines) {
            val keep = out.subList(0, maxLines).toMutableList()
            keep[maxLines - 1] = keep[maxLines - 1] + "…"
            return keep
        }
        return out
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val ss = s % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, ss) else String.format("%02d:%02d", m, ss)
    }

    private fun drawBackground(c: Canvas, w: Float, h: Float) {
        val b = bg
        if (b != null) {
            val k = max(w / b.width, h / b.height)
            val bw = b.width * k
            val bh = b.height * k
            rf.set((w - bw) / 2f, (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f)
            c.drawBitmap(b, null, rf, ip)
        } else {
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Color.parseColor("#6B5236"), Color.parseColor("#4A4A55"), Color.parseColor("#2B2F40")),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
        }
        // peredup tipis agar teks terbaca
        p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Color.argb(90, 0, 0, 0), Color.argb(20, 0, 0, 0), Color.argb(120, 0, 0, 0)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }

    private fun mic(c: Canvas, cx: Float, cy: Float, s: Float, col: Int, slash: Boolean) {
        p.color = col; p.style = Paint.Style.FILL
        rf.set(cx - s * 0.14f, cy - s * 0.42f, cx + s * 0.14f, cy + s * 0.08f)
        c.drawRoundRect(rf, s * 0.14f, s * 0.14f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.07f; p.strokeCap = Paint.Cap.ROUND
        rf.set(cx - s * 0.27f, cy - s * 0.2f, cx + s * 0.27f, cy + s * 0.27f)
        c.drawArc(rf, 0f, 180f, false, p)
        c.drawLine(cx, cy + s * 0.27f, cx, cy + s * 0.4f, p)
        if (slash) {
            p.strokeWidth = s * 0.09f
            c.drawLine(cx - s * 0.36f, cy - s * 0.4f, cx + s * 0.36f, cy + s * 0.42f, p)
        }
        p.style = Paint.Style.FILL
    }

    private fun glassCircle(c: Canvas, cx: Float, cy: Float, r: Float, on: Boolean, press: Boolean) {
        p.style = Paint.Style.FILL
        p.color = if (on) Color.argb(240, 255, 255, 255) else Color.argb(if (press) 90 else 62, 255, 255, 255)
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f * d
        p.color = Color.argb(if (on) 0 else 46, 255, 255, 255)
        c.drawCircle(cx, cy, r - 0.5f * d, p)
        p.style = Paint.Style.FILL
    }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastT == 0L) 0.016f else ((now - lastT) / 1e9f).coerceIn(0.001f, 0.033f)
        lastT = now
        var busy = ap.step(dt)
        if (knob.step(dt)) busy = true
        if (exiting && !busy && ap.v <= 0.002f && !goneSent) { goneSent = true; post { onGone?.invoke() } }
        val al = ap.v.coerceIn(0f, 1f)
        if (al <= 0.002f) { if (busy) postInvalidateOnAnimation(); return }

        val w = width.toFloat()
        val h = height.toFloat()
        val t = SystemClock.uptimeMillis() / 1000f
        val layer = c.saveLayerAlpha(0f, 0f, w, h, (al * 255f).toInt())
        val sc = 1.04f - 0.04f * ap.v.coerceIn(0f, 1f)
        c.scale(sc, sc, w / 2f, h / 2f)
        drawBackground(c, w, h)

        val top = 56f * d
        if (incoming) {
            // nama besar bergaya poster kontak
            val lines = wrap(title.ifEmpty { "Tidak dikenal" }, 50f * d, w - 56f * d, 2)
            var y = top + 92f * d
            val size = if (lines.size > 1) 50f * d else 58f * d
            for (ln in lines) { text(c, ln, w / 2f, y, size, Color.WHITE, 1f, bold = true); y += size * 1.05f }
            text(c, sub.ifEmpty { "Panggilan masuk" }, w / 2f, y + 10f * d, 17f * d, Color.argb(215, 255, 255, 255), 1f)

            // jalur geser untuk menjawab
            val tw = w - 48f * d
            val th = 76f * d
            val tl = 24f * d
            val tt = h - 92f * d - th - 16f * d
            trackR.set(tl, tt, tl + tw, tt + th)
            p.color = Color.argb(70, 255, 255, 255)
            c.drawRoundRect(trackR, th / 2f, th / 2f, p)
            val kr = 32f * d
            val kMin = tl + th / 2f
            val kMax = tl + tw - th / 2f
            val kx = kMin + (kMax - kMin) * (knob.v / 100f)
            val shimmer = 0.5f + 0.35f * sin(t * 3.2f)
            val fade = (1f - knob.v / 60f).coerceIn(0f, 1f)
            text(c, "geser untuk menjawab", (kMin + kMax) / 2f + 22f * d, tt + th / 2f + 6f * d, 17f * d, Color.WHITE, shimmer * fade)
            knobR.set(kx - kr, tt + th / 2f - kr, kx + kr, tt + th / 2f + kr)
            p.color = Color.WHITE
            c.drawCircle(kx, tt + th / 2f, kr, p)
            drawIcon(c, R.drawable.ic_phone, kx, tt + th / 2f, 30f * d, Color.parseColor("#30D158"))
            text(c, "Tekan Kembali untuk menolak", w / 2f, h - 44f * d, 13f * d, Color.argb(170, 255, 255, 255), 1f)
            busy = true
        } else {
            // kepala: avatar + waktu + nama
            val ax = 26f * d
            val ay = top + 6f * d
            val asz = 54f * d
            headR.set(0f, 0f, w, ay + asz + 24f * d)
            val a0 = art
            rf.set(ax, ay, ax + asz, ay + asz)
            if (a0 != null) {
                c.save()
                val clip = Path(); clip.addRoundRect(rf, 14f * d, 14f * d, Path.Direction.CW)
                c.clipPath(clip)
                c.drawBitmap(a0, null, rf, ip)
                c.restore()
            } else {
                p.shader = LinearGradient(0f, ay, 0f, ay + asz, Color.parseColor("#8E8E93"), Color.parseColor("#48484A"), Shader.TileMode.CLAMP)
                c.drawRoundRect(rf, 14f * d, 14f * d, p)
                p.shader = null
                text(c, title.trim().take(1).uppercase(), ax + asz / 2f, ay + asz / 2f + 9f * d, 26f * d, Color.WHITE, 1f)
            }
            val tx = ax + asz + 14f * d
            text(c, fmt(counter()), tx, ay + 20f * d, 17f * d, Color.argb(200, 255, 255, 255), 1f, Paint.Align.LEFT)
            val nm = wrap(title.ifEmpty { "Panggilan" }, 28f * d, w - tx - 20f * d, 1)[0]
            text(c, nm, tx, ay + 52f * d, 28f * d, Color.WHITE, 1f, Paint.Align.LEFT, bold = true)

            // tombol kaca
            val r = 36f * d
            val gx = floatArrayOf(w * 0.2f, w * 0.5f, w * 0.8f)
            val y1 = h - 330f * d
            val y2 = h - 200f * d
            val spec = arrayOf(Triple(0, gx[0], y1), Triple(1, gx[1], y1), Triple(2, gx[2], y1))
            for ((i, x, y) in spec) {
                btnR[i].set(x - r, y - r, x + r, y + r)
                val on = (i == 0 && speakerOn) || (i == 1 && muteOn)
                glassCircle(c, x, y, r, on, downBtn == i)
                val col = if (on) Color.rgb(30, 30, 34) else Color.WHITE
                when (i) {
                    0 -> drawIcon(c, R.drawable.ic_a_volume_up, x, y, 34f * d, col)
                    1 -> mic(c, x, y, 40f * d, col, muteOn)
                    else -> drawIcon(c, R.drawable.ic_a_menu, x, y, 30f * d, col)
                }
                val lb = when (i) { 0 -> "Speaker"; 1 -> "Mute"; else -> "Aplikasi" }
                text(c, lb, x, y + r + 20f * d, 13f * d, Color.WHITE, 0.95f)
            }
            val ex = w * 0.5f
            btnR[3].set(ex - r, y2 - r, ex + r, y2 + r)
            p.color = Color.parseColor(if (downBtn == 3) "#C4281F" else "#E5322A")
            c.drawCircle(ex, y2, r, p)
            drawIcon(c, R.drawable.ic_phone_down, ex, y2, 40f * d, Color.WHITE)
            text(c, "Akhiri", ex, y2 + r + 20f * d, 13f * d, Color.WHITE, 0.95f)
            text(c, "Tekan Kembali untuk mengakhiri • ketuk atas untuk perkecil", w / 2f, h - 44f * d, 12f * d, Color.argb(160, 255, 255, 255), 1f)
            busy = false
            postInvalidateDelayed(450)   // jam berdetak
        }
        c.restoreToCount(layer)
        if (busy) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y
        if (incoming) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (knobR.contains(x, y)) { dragging = true; dragDx = x - knobR.centerX(); return true }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        val kMin = trackR.left + trackR.height() / 2f
                        val kMax = trackR.right - trackR.height() / 2f
                        val f = ((x - dragDx - kMin) / max(1f, kMax - kMin)).coerceIn(0f, 1f)
                        knob.v = f * 100f; knob.vel = 0f; knob.tgt = f * 100f
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        if (knob.v > 78f && e.actionMasked == MotionEvent.ACTION_UP) { knob.tgt = 100f; onAnswer?.invoke() }
                        else { knob.tgt = 0f }
                        invalidate()
                    }
                    return true
                }
            }
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downBtn = (0..3).firstOrNull { btnR[it].contains(x, y) } ?: -1; invalidate() }
            MotionEvent.ACTION_UP -> {
                val up = (0..3).firstOrNull { btnR[it].contains(x, y) } ?: -1
                if (up != -1 && up == downBtn) {
                    when (up) { 0 -> onSpeaker?.invoke(); 1 -> onMute?.invoke(); 2 -> onApp?.invoke(); 3 -> onEnd?.invoke() }
                } else if (downBtn == -1 && headR.contains(x, y)) onMinimize?.invoke()
                downBtn = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { downBtn = -1; invalidate() }
        }
        return true
    }
}

/** Menyinkronkan layar panggilan penuh dengan aktivitas panggilan di Dynamic Island (telepon biasa, WhatsApp, dll). */
class CallScreenController(
    private val svc: AccessibilityService,
    private val cfg: Cfg,
    private val wm: WindowManager
) {
    private val h = Handler(Looper.getMainLooper())
    private val am: AudioManager = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val km: KeyguardManager = svc.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    private var view: CallScreenView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var wantActive = false       // layar berlangsung ditampilkan (dijawab dari layar ini / dibuka dari island)
    private var minimized = false
    private var dismissedKey = ""
    private var demoMode = 0             // 0 = nyata, 1 = demo masuk, 2 = demo berlangsung
    private var demoAct: Act? = null
    private var bgBmp: Bitmap? = null
    private var bgVer = -1

    private fun keyOf(a: Act) = a.key.ifEmpty { a.src + a.pkg }

    fun register() {
        IslandBus.callSync = { sync() }
        IslandBus.callOpen = { a -> openFromIsland(a) }
    }

    fun destroy() {
        if (IslandBus.callOpen != null) IslandBus.callOpen = null
        if (IslandBus.callSync != null) IslandBus.callSync = null
        remove()
    }

    private fun allowed(): Boolean {
        if (!cfg.callFull || Build.VERSION.SDK_INT < 21) return false
        if (cfg.callLockedOnly && !km.isKeyguardLocked) return false
        return true
    }

    fun sync() {
        if (demoMode != 0) return
        val e = IslandBus.engine
        val ring = e?.acts?.firstOrNull { it.type == IslandType.CALL_IN }
        val act = e?.acts?.firstOrNull { it.type == IslandType.CALL }
        when {
            ring != null -> {
                if (keyOf(ring) == dismissedKey) {
                    if (wantActive && allowed()) showActive(ring, false) else hide()
                } else if (allowed()) showIncoming(ring) else hide()
            }
            act != null -> {
                if (wantActive && !minimized && allowed()) showActive(act, true) else hide()
            }
            else -> { wantActive = false; minimized = false; dismissedKey = ""; hide() }
        }
    }

    private fun openFromIsland(a: Act): Boolean {
        if (!allowed() || a.src == "demo") return false
        wantActive = true; minimized = false
        showActive(a, true)
        return true
    }

    // ------------------------------------------------------------------ tampilan

    private fun ensureView(): CallScreenView? {
        view?.let { return it }
        val v = CallScreenView(svc)
        val l = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        )
        l.gravity = Gravity.TOP or Gravity.LEFT
        l.layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        v.isFocusable = true
        v.isFocusableInTouchMode = true
        v.onGone = { if (view === v) removeNow() }
        try { wm.addView(v, l) } catch (_: Throwable) { return null }
        view = v; lp = l
        loadBg(v)
        v.enter()
        v.post { v.requestFocus() }
        return v
    }

    private fun loadBg(v: CallScreenView) {
        val ver = cfg.i("callBgVer", 0)
        if (ver != bgVer || bgBmp == null) {
            bgVer = ver
            bgBmp?.recycle(); bgBmp = null
            val f = File(svc.filesDir, "call_bg.jpg")
            if (f.exists()) {
                bgBmp = try {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, o)
                    var ss = 1
                    while (o.outWidth / ss > 1440 || o.outHeight / ss > 2560) ss *= 2
                    BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = ss })
                } catch (_: Throwable) { null }
            }
        }
        v.bg = bgBmp
    }

    private fun fill(v: CallScreenView, a: Act) {
        v.title = a.title
        v.sub = a.sub
        v.art = a.art
        v.accent = if (a.accent != 0) a.accent else Color.parseColor("#30D158")
        v.speakerOn = am.isSpeakerphoneOn
        v.muteOn = am.isMicrophoneMute
    }

    private fun showIncoming(a: Act) {
        val v = ensureView() ?: return
        v.incoming = true
        fill(v, a)
        v.onAnswer = { answer(a) }
        v.onEnd = { decline(a) }
        v.invalidate()
    }

    private fun showActive(a: Act, real: Boolean) {
        val v = ensureView() ?: return
        v.incoming = false
        fill(v, a)
        val base = SystemClock.elapsedRealtime()
        v.counter = if (real && a.type == IslandType.CALL) { { a.counter() } } else if (a.src == "demo") { { a.counter() } } else { { SystemClock.elapsedRealtime() - base } }
        v.onEnd = { endCall(a) }
        v.onSpeaker = { toggleSpeaker(v) }
        v.onMute = { toggleMute(v) }
        v.onApp = { openApp(a) }
        v.onMinimize = { minimized = true; hide() }
        v.invalidate()
    }

    fun hide() {
        view?.exit()
    }

    private fun removeNow() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null; lp = null
    }

    fun remove() {
        h.removeCallbacksAndMessages(null)
        removeNow()
        bgBmp?.recycle(); bgBmp = null; bgVer = -1
    }

    // ------------------------------------------------------------------ aksi

    private fun perform(a: Act, id: String) {
        if (a.src == "demo") return
        val pi = a.actions[id]
        if (pi != null) { runCatching { pi.send() }; return }
        a.onAction?.invoke(id)
    }

    private fun answer(a: Act) {
        wantActive = true; minimized = false
        dismissedKey = keyOf(a)
        perform(a, "accept")
        if (demoMode == 1) {
            demoMode = 2
            val d = Act(IslandType.CALL)
            d.title = a.title; d.src = "demo"; d.baseMs = SystemClock.elapsedRealtime()
            demoAct = d
            showActive(d, false)
            return
        }
        showActive(a, false)
    }

    private fun decline(a: Act) {
        if (view?.incoming == true) {
            dismissedKey = keyOf(a)
            perform(a, "decline")
        } else {
            perform(a, "end")
        }
        wantActive = false
        if (demoMode != 0) demoMode = 0
        hide()
    }

    private fun endCall(a: Act) {
        perform(a, "end")
        if (a.type == IslandType.CALL_IN) perform(a, "decline")
        wantActive = false
        if (demoMode != 0) demoMode = 0
        hide()
    }

    private fun toggleSpeaker(v: CallScreenView) {
        runCatching { am.isSpeakerphoneOn = !am.isSpeakerphoneOn }
        v.speakerOn = am.isSpeakerphoneOn
        v.invalidate()
    }

    private fun toggleMute(v: CallScreenView) {
        runCatching { am.isMicrophoneMute = !am.isMicrophoneMute }
        v.muteOn = am.isMicrophoneMute
        v.invalidate()
    }

    private fun openApp(a: Act) {
        minimized = true
        hide()
        runCatching { a.open?.send() }
    }

    /** coba dari menu: layar panggilan masuk, lalu berlangsung setelah dijawab */
    fun demo() {
        demoMode = 1
        wantActive = false; minimized = false; dismissedKey = ""
        val a = Act(IslandType.CALL_IN)
        a.title = "Feng"; a.sub = "Panggilan masuk"; a.src = "demo"
        demoAct = a
        showIncoming(a)
    }
}
