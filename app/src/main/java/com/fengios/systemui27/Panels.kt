package com.fengios.systemui27

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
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
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class NCard(
    val key: String, val pkg: String, val app: String, val title: String, val text: String,
    val whenMs: Long, val icon: Bitmap?, val avatar: Bitmap?, val pi: PendingIntent?
)

private class Group(val pkg: String) {
    var cards: List<NCard> = emptyList()
    val exp = Sp(0f, 0.86f, 22f)    // 0..100: tumpukan -> terbuka
    val vis = Sp(100f, 0.92f, 26f)  // 0..100: terlihat -> hilang (disembunyikan / dihapus)
    var gone = false
}

private class Hit(val r: RectF, val id: String, val ref: String = "")

/**
 * Panel layar penuh bergaya iOS 27: Notification Center (mode 0) dan Control Center (mode 1).
 * Latar = tangkapan layar yang membesar, memudar ke blur dan menggelap saat panel ditarik.
 */
class PanelView(ctx: Context, val mode: Int, private val ctl: PanelController) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val font: Typeface = try { resources.getFont(R.font.inter_semibold) } catch (_: Throwable) { Typeface.create("sans-serif-medium", Typeface.BOLD) }
    private val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    private val prog = Sp(0f, 0.88f, 20f)      // 0..100
    private var ready = false
    private var closing = false
    private var goneSent = false
    private var pulling = true
    private var lastT = 0L

    var sharp: Bitmap? = null
    var blur: Bitmap? = null
    var onGone: (() -> Unit)? = null
    var onOpened: (() -> Unit)? = null
    var onClosing: (() -> Unit)? = null
    var lastPullT = SystemClock.uptimeMillis()
    var closeT = 0L
    var opened = false
    val isPulling get() = pulling && !opened && !closing

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ip = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rf = RectF()
    private val path = Path()
    private val icons = HashMap<Int, Bitmap?>()
    private val hits = ArrayList<Hit>()

    // ---- keadaan notifikasi
    private val groups = LinkedHashMap<String, Group>()
    private val hiddenPkgs = HashSet<String>()
    private var swipeKey: String? = null
    private val swipeX = Sp(0f, 0.85f, 26f)
    private var swipeOpen = false
    private var scrollY = 0f
    private var maxScroll = 0f
    private val hCache = HashMap<String, Float>()

    // ---- keadaan sentuh
    private var downX = 0f
    private var downY = 0f
    private var downHit: Hit? = null
    private var mode0 = 0                 // 0 belum tentu, 1 swipe kartu, 2 scroll, 3 tarik tutup, 4 slider
    private var sliderId = ""
    private var pressedId = ""
    private var vt: VelocityTracker? = null
    private var lastRefresh = 0L
    private var csBright = 0.5f
    private var csVol = 0.5f
    private var csSliderTouch = false

    val progress get() = prog.v / 100f

    fun beginReady() { ready = true; prepBright(); refresh(); invalidate() }

    // ---------------------------------------------------------------- tarikan dari tepi atas

    fun setPull(f: Float) { lastPullT = SystemClock.uptimeMillis(); pulling = true; closing = false; val v = f.coerceIn(0f, 1f) * 100f; prog.v = v; prog.tgt = v; prog.vel = 0f; invalidate() }

    fun releasePull(vy: Float) {
        pulling = false
        if (progress > 0.30f || vy > 1100f * d) open() else close()
    }

    fun open() { opened = true; onOpened?.invoke(); closing = false; pulling = false; prog.z = 0.86f; prog.w = 20f; prog.tgt = 100f; refresh(); invalidate() }
    fun close() { closeT = SystemClock.uptimeMillis(); opened = false; onClosing?.invoke(); closing = true; pulling = false; prog.z = 1f; prog.w = 24f; prog.tgt = 0f; invalidate() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) close(); return true }
        return super.dispatchKeyEvent(e)
    }

    override fun onDetachedFromWindow() {
        icons.values.forEach { it?.recycle() }; icons.clear()
        sharp?.recycle(); sharp = null
        blur?.recycle(); blur = null
        bright?.recycle(); bright = null
        super.onDetachedFromWindow()
    }

    private fun icon(id: Int): Bitmap? =
        icons.getOrPut(id) { try { BitmapFactory.decodeResource(resources, id) } catch (_: Throwable) { null } }

    // ---------------------------------------------------------------- penggambar dasar

    private fun drawIcon(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, col: Int?, a: Float = 1f) {
        val bm = icon(id) ?: return
        val k = size / max(bm.width, bm.height).toFloat()
        c.save()
        c.translate(cx, cy)
        c.scale(k, k)
        ip.colorFilter = if (col != null) PorterDuffColorFilter(col, PorterDuff.Mode.SRC_IN) else null
        ip.alpha = (255f * a.coerceIn(0f, 1f)).toInt()
        c.drawBitmap(bm, -bm.width / 2f, -bm.height / 2f, ip)
        ip.colorFilter = null; ip.alpha = 255
        c.restore()
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, col: Int, a: Float = 1f, align: Paint.Align = Paint.Align.LEFT, tf: Typeface = body, maxW: Float = 0f) {
        tp.typeface = tf
        tp.textSize = size
        tp.textAlign = align
        tp.color = col
        tp.alpha = (Color.alpha(col) * a.coerceIn(0f, 1f)).toInt()
        var str = s
        if (maxW > 0f && tp.measureText(str) > maxW) {
            val n = tp.breakText(str, true, maxW - tp.measureText("…"), null)
            str = str.take(max(0, n)) + "…"
        }
        c.drawText(str, x, y, tp)
    }

    private fun wrap(s: String, size: Float, maxW: Float, maxLines: Int, tf: Typeface): List<String> {
        tp.typeface = tf; tp.textSize = size
        val out = ArrayList<String>()
        for (para in s.split("\n")) {
            var cur = ""
            for (w in para.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
                val t = if (cur.isEmpty()) w else "$cur $w"
                if (tp.measureText(t) <= maxW || cur.isEmpty()) cur = t else { out.add(cur); cur = w }
            }
            if (cur.isNotEmpty()) out.add(cur)
        }
        if (out.isEmpty()) out.add("")
        if (out.size > maxLines) {
            val keep = out.subList(0, maxLines).toMutableList()
            keep[maxLines - 1] = keep[maxLines - 1].trimEnd() + "…"
            return keep
        }
        return out
    }

    private val brighten: ColorMatrixColorFilter = run {
        val cm = ColorMatrix()
        cm.setSaturation(1.35f)
        val m = floatArrayOf(1.12f, 0f, 0f, 0f, 6f, 0f, 1.12f, 0f, 0f, 6f, 0f, 0f, 1.12f, 0f, 6f, 0f, 0f, 0f, 1f, 0f)
        cm.postConcat(ColorMatrix(m))
        ColorMatrixColorFilter(cm)
    }

    private var bright: Bitmap? = null
    private val gbox = RectF()
    private val gband = RectF()
    private val srcR = Rect()
    private val gm = android.graphics.Matrix()
    private val unitRim: Shader = LinearGradient(0f, 0f, 1f, 1f,
        intArrayOf(Color.argb(150, 255, 255, 255), Color.argb(34, 255, 255, 255), Color.argb(28, 255, 255, 255), Color.argb(110, 255, 255, 255)),
        floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP)
    private val unitTop: Shader = LinearGradient(0f, 0f, 0f, 1f, Color.argb(70, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP)

    private fun prepBright() {
        val b = blur ?: return
        bright?.recycle()
        val nb = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(nb)
        val pp = Paint(Paint.FILTER_BITMAP_FLAG)
        pp.colorFilter = brighten
        cv.drawBitmap(b, 0f, 0f, pp)
        bright = nb
    }

    /** kaca: blur latar (sudah dicerahkan sekali) hanya digambar di area tile, + tint, kilau atas, dan rim */
    private fun glass(c: Canvas, r: RectF, rad: Float, alpha: Float, dark: Float = 0.10f, tint: Int = 0) {
        gbox.set(r)   // salin: pemanggil boleh memakai ulang RectF miliknya
        path.reset()
        path.addRoundRect(gbox, rad, rad, Path.Direction.CW)
        c.save()
        c.clipPath(path)
        val bl = bright
        if (bl != null && width > 0 && height > 0) {
            val sx = bl.width / width.toFloat()
            val sy = bl.height / height.toFloat()
            val l = (gbox.left * sx).toInt().coerceIn(0, bl.width - 1)
            val t = (gbox.top * sy).toInt().coerceIn(0, bl.height - 1)
            val rr = max(l + 1, (gbox.right * sx).toInt().coerceIn(1, bl.width))
            val bb = max(t + 1, (gbox.bottom * sy).toInt().coerceIn(1, bl.height))
            srcR.set(l, t, rr, bb)
            bp.colorFilter = null
            bp.alpha = (255f * alpha).toInt()
            c.drawBitmap(bl, srcR, gbox, bp)
            bp.alpha = 255
        } else {
            p.shader = null
            p.color = Color.argb((90f * alpha).toInt(), 40, 44, 56)
            c.drawRect(gbox, p)
        }
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = Color.argb((255f * dark * alpha).toInt(), 0, 0, 0)
        c.drawRect(gbox, p)
        p.color = Color.argb((255f * 0.13f * alpha).toInt(), 255, 255, 255)
        c.drawRect(gbox, p)
        if (tint != 0) {
            p.color = Color.argb((Color.alpha(tint) * alpha).toInt(), Color.red(tint), Color.green(tint), Color.blue(tint))
            c.drawRect(gbox, p)
        }
        val band = min(gbox.height(), 46f * d)
        gm.setScale(1f, band)
        gm.postTranslate(0f, gbox.top)
        unitTop.setLocalMatrix(gm)
        p.shader = unitTop
        p.alpha = (255f * alpha).toInt()
        gband.set(gbox.left, gbox.top, gbox.right, gbox.top + band)
        c.drawRect(gband, p)
        p.shader = null
        c.restore()
        val sw = 1.1f * d
        gband.set(gbox); gband.inset(sw / 2f, sw / 2f)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw
        gm.setScale(gbox.width(), gbox.height())
        gm.postTranslate(gbox.left, gbox.top)
        unitRim.setLocalMatrix(gm)
        p.shader = unitRim
        p.alpha = (255f * alpha).toInt()
        c.drawRoundRect(gband, rad - sw / 2f, rad - sw / 2f, p)
        p.shader = null; p.style = Paint.Style.FILL; p.alpha = 255
    }

    private fun circle(c: Canvas, cx: Float, cy: Float, r: Float, alpha: Float, tint: Int = 0, dark: Float = 0.10f) {
        rf.set(cx - r, cy - r, cx + r, cy + r)
        glass(c, rf, r, alpha, dark, tint)
    }

    // ---------------------------------------------------------------- loop utama

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastT == 0L) 0.016f else ((now - lastT) / 1e9f).coerceIn(0.001f, 0.033f)
        lastT = now
        var busy = false
        if (!pulling) busy = prog.step(dt)
        if (swipeX.step(dt)) busy = true
        for (g in groups.values) { if (g.exp.step(dt)) busy = true; if (g.vis.step(dt)) busy = true }
        val pr = progress.coerceIn(0f, 1f)
        if (closing && !busy && prog.v <= 0.2f && !goneSent) { goneSent = true; post { onGone?.invoke() } }
        if (!ready) { postInvalidateOnAnimation(); return }

        val w = width.toFloat()
        val h = height.toFloat()
        hits.clear()

        // ---- transisi wallpaper: layar asli membesar -> blur -> gelap
        val sh = sharp
        if (sh != null) {
            val z = 1f + 0.075f * pr
            rf.set(w / 2f * (1f - z), h / 2f * (1f - z), w / 2f * (1f + z), h / 2f * (1f + z))
            bp.alpha = 255
            c.drawBitmap(sh, null, rf, bp)
        } else {
            p.color = Color.argb((255f * 0.0f).toInt(), 0, 0, 0)
        }
        val bl = blur
        if (bl != null) {
            val z = 1f + 0.075f * pr
            rf.set(w / 2f * (1f - z), h / 2f * (1f - z), w / 2f * (1f + z), h / 2f * (1f + z))
            bp.colorFilter = null
            bp.alpha = (255f * min(1f, pr * 1.25f)).toInt()
            c.drawBitmap(bl, null, rf, bp)
            bp.alpha = 255
        }
        val dim = if (mode == 1) 0.46f else 0.30f
        p.color = Color.argb((255f * dim * pr).toInt(), 0, 0, 0)
        c.drawRect(0f, 0f, w, h, p)

        if (mode == 0) drawNotif(c, w, h, pr) else drawControl(c, w, h, pr)

        if (now - lastRefresh > 1_000_000_000L && progress > 0.9f) refresh()
        if (busy || pulling || csSliderTouch || mode0 != 0 || closing || progress < 0.99f) postInvalidateOnAnimation() else postInvalidateDelayed(500)
    }

    private fun refresh() {
        lastRefresh = System.nanoTime()
        if (mode == 0) syncCards() else ctl.refreshState()
    }

    // ================================================================ NOTIFICATION CENTER

    private fun syncCards() {
        val list = ctl.notifs()
        val by = LinkedHashMap<String, MutableList<NCard>>()
        for (n in list) by.getOrPut(n.pkg) { ArrayList() }.add(n)
        for ((pkg, cs) in by) {
            val g = groups.getOrPut(pkg) { Group(pkg) }
            g.cards = cs.sortedByDescending { it.whenMs }
            if (g.gone) { g.gone = false; g.vis.tgt = 100f }
        }
        for (g in groups.values) if (!by.containsKey(g.pkg)) { g.gone = true; g.vis.tgt = 0f; g.cards = g.cards }
        val it = groups.entries.iterator()
        while (it.hasNext()) { val g = it.next().value; if (g.gone && g.vis.v < 0.5f) it.remove() }
    }

    private fun cardH(card: NCard, cw: Float, lines: Int): Float {
        val key = card.key + "|" + lines + "|" + cw.toInt()
        return hCache.getOrPut(key) {
            val n = wrap(card.text, 15f * d, cw - 112f * d, lines, body).size
            max(76f * d, 16f * d + 22f * d + n * 19f * d + 16f * d)
        }
    }

    private fun agoText(ms: Long): String {
        val m = (System.currentTimeMillis() - ms) / 60000
        return when {
            m < 1 -> ctl.t("now")
            m < 60 -> "${m}m ${ctl.t("ago")}"
            m < 1440 -> "${m / 60}h ${ctl.t("ago")}"
            else -> "${m / 1440}d ${ctl.t("ago")}"
        }
    }

    private fun drawCardBody(c: Canvas, card: NCard, r: RectF, alpha: Float, lines: Int, showText: Boolean) {
        glass(c, r, 24f * d, alpha)
        if (!showText) return
        val ax = r.left + 18f * d + 23f * d
        val ay = r.top + 38f * d
        val av = card.avatar
        val ic = card.icon
        if (av != null) {
            c.save()
            path.reset(); path.addCircle(ax, ay, 23f * d, Path.Direction.CW); c.clipPath(path)
            rf.set(ax - 23f * d, ay - 23f * d, ax + 23f * d, ay + 23f * d)
            ip.alpha = (255f * alpha).toInt(); c.drawBitmap(av, null, rf, ip); ip.alpha = 255
            c.restore()
            if (ic != null) {
                rf.set(ax + 6f * d, ay + 6f * d, ax + 26f * d, ay + 26f * d)
                ip.alpha = (255f * alpha).toInt(); c.drawBitmap(ic, null, rf, ip); ip.alpha = 255
            }
        } else if (ic != null) {
            rf.set(ax - 23f * d, ay - 23f * d, ax + 23f * d, ay + 23f * d)
            c.save()
            path.reset(); path.addRoundRect(rf, 11f * d, 11f * d, Path.Direction.CW); c.clipPath(path)
            ip.alpha = (255f * alpha).toInt(); c.drawBitmap(ic, null, rf, ip); ip.alpha = 255
            c.restore()
        }
        val tx = r.left + 80f * d
        val rw = r.right - 16f * d
        text(c, agoText(card.whenMs), rw, r.top + 30f * d, 13f * d, Color.argb(190, 235, 235, 245), alpha, Paint.Align.RIGHT)
        text(c, card.title.ifEmpty { card.app }, tx, r.top + 30f * d, 16f * d, Color.WHITE, alpha, Paint.Align.LEFT, font, rw - tx - 60f * d)
        var y = r.top + 52f * d
        for (ln in wrap(card.text, 15f * d, r.width() - 112f * d, lines, body)) {
            text(c, ln, tx, y + 4f * d, 15f * d, Color.argb(235, 255, 255, 255), alpha, Paint.Align.LEFT, body, rw - tx)
            y += 19f * d
        }
    }

    private fun drawNotif(c: Canvas, w: Float, h: Float, pr: Float) {
        val ease = pr * pr * (3f - 2f * pr)
        c.save()
        c.translate(0f, -(1f - ease) * h * 0.22f)
        val a = ease

        // tanggal & jam
        val df = SimpleDateFormat("EEE MMM d", ctl.locale())
        val tf = SimpleDateFormat("H:mm", ctl.locale())
        val dateS = df.format(Date())
        val timeS = tf.format(Date())
        val top = 70f * d
        text(c, dateS, w / 2f, top + 14f * d, 22f * d, Color.argb(215, 255, 255, 255), a, Paint.Align.CENTER, font)
        tp.typeface = light; tp.textSize = 118f * d
        p.shader = null
        text(c, timeS, w / 2f, top + 128f * d, 118f * d, Color.argb(205, 255, 255, 255), a, Paint.Align.CENTER, light)
        c.restore()

        val mg = 27f * d
        val cw = w - 2 * mg
        val bottomLimit = h - 160f * d
        val topLimit = top + 170f * d
        val avail = bottomLimit - topLimit

        // ---- susun tata letak
        val visible = groups.values.filter { !hiddenPkgs.contains(it.pkg) && it.cards.isNotEmpty() }
        val hiddenCount = groups.values.filter { hiddenPkgs.contains(it.pkg) }.sumOf { it.cards.size }
        val gap = 10f * d
        var total = 0f
        val gh = HashMap<String, Float>()
        for (g in visible) {
            val front = g.cards[0]
            val e = g.exp.v / 100f
            val fh = cardH(front, cw, if (g.cards.size > 1) 2 else 3)
            val collapsed = fh + (if (g.cards.size > 1) min(g.cards.size - 1, 2) * 9f * d else 0f)
            var expanded = 38f * d
            for ((i, cd) in g.cards.withIndex()) expanded += cardH(cd, cw, 3) + (if (i > 0) gap else 0f)
            val hh = (collapsed + (expanded - collapsed) * e) * (g.vis.v / 100f)
            gh[g.pkg] = hh
            total += hh + gap * (g.vis.v / 100f)
        }
        val chipH = if (hiddenCount > 0) 44f * d + gap else 0f
        total += chipH
        maxScroll = max(0f, total - avail)
        scrollY = scrollY.coerceIn(0f, maxScroll)
        var y = if (total >= avail) topLimit - scrollY else bottomLimit - total

        if (hiddenCount > 0) {
            val label = "$hiddenCount ${ctl.t("hidden")} · ${ctl.t("Show")}"
            tp.typeface = font; tp.textSize = 14f * d
            val cwid = tp.measureText(label) + 36f * d
            rf.set(w / 2f - cwid / 2f, y, w / 2f + cwid / 2f, y + 36f * d)
            val r = RectF(rf)
            glass(c, r, 18f * d, a)
            text(c, label, w / 2f, y + 23f * d, 14f * d, Color.WHITE, a, Paint.Align.CENTER, font)
            hits.add(Hit(r, "unhide"))
            y += chipH
        }

        if (visible.isEmpty() && hiddenCount == 0) {
            if (!ctl.listenerOn()) {
                val r = RectF(mg, bottomLimit - 84f * d, w - mg, bottomLimit - 8f * d)
                glass(c, r, 24f * d, a)
                text(c, ctl.t("Notification access is off"), w / 2f, r.top + 33f * d, 16f * d, Color.WHITE, a, Paint.Align.CENTER, font)
                text(c, ctl.t("Tap to enable"), w / 2f, r.top + 58f * d, 14f * d, Color.argb(200, 255, 255, 255), a, Paint.Align.CENTER, body)
                hits.add(Hit(r, "enableAccess"))
            } else {
                text(c, ctl.t("No Older Notifications"), w / 2f, bottomLimit - 18f * d, 15f * d, Color.argb(190, 255, 255, 255), a, Paint.Align.CENTER, font)
            }
        }

        c.save()
        c.clipRect(0f, topLimit - 6f * d, w, bottomLimit + 8f * d)
        for (g in visible) {
            val vis = g.vis.v / 100f
            val e = g.exp.v / 100f
            val front = g.cards[0]
            val multi = g.cards.size > 1
            val fh = cardH(front, cw, if (multi) 2 else 3)
            val hh = gh[g.pkg] ?: 0f
            val al = a * vis
            val rise = (1f - ease) * 40f * d
            if (hh > 1f) {
                // tombol grup saat terbuka
                if (multi && e > 0.02f) {
                    val hy = y + rise
                    val sl = RectF(w - mg - 150f * d, hy, w - mg - 78f * d, hy + 30f * d)
                    val cl = RectF(w - mg - 70f * d, hy, w - mg, hy + 30f * d)
                    glass(c, sl, 15f * d, al * e)
                    glass(c, cl, 15f * d, al * e)
                    text(c, ctl.t("Show Less"), sl.centerX(), sl.top + 20f * d, 12.5f * d, Color.WHITE, al * e, Paint.Align.CENTER, font)
                    text(c, ctl.t("Clear"), cl.centerX(), cl.top + 20f * d, 12.5f * d, Color.WHITE, al * e, Paint.Align.CENTER, font)
                    hits.add(Hit(sl, "less", g.pkg)); hits.add(Hit(cl, "clearGroup", g.pkg))
                }
                // kartu belakang (tumpukan) lalu kartu depan / semua kartu
                val n = g.cards.size
                for (i in n - 1 downTo 0) {
                    val cd = g.cards[i]
                    val chh = cardH(cd, cw, if (multi && e < 0.5f) 2 else 3)
                    // posisi tumpukan vs terbuka
                    val peek = min(i, 2)
                    val cy0 = y + peek * 9f * d
                    var ey = y + 38f * d * (if (multi) 1f else 0f)
                    for (k in 0 until i) ey += cardH(g.cards[k], cw, 3) + gap
                    val cy = cy0 + (ey - cy0) * e
                    val inset = (peek * 9f * d) * (1f - e)
                    val cardAlpha = if (i <= 2) 1f else e
                    if (cardAlpha < 0.02f) continue
                    var left = mg + inset
                    var right = w - mg - inset
                    val isSw = swipeKey == cd.key && (i == 0 || e > 0.5f)
                    val sx = if (isSw) swipeX.v else 0f
                    if (isSw && sx < -4f * d) {
                        // tombol Hide / Clear di belakang kartu
                        val by = cy + rise
                        val bh = min(chh, 62f * d)
                        val hb = RectF(w - mg - 164f * d, by + (chh - bh) / 2f, w - mg - 86f * d, by + (chh + bh) / 2f)
                        val cb = RectF(w - mg - 78f * d, by + (chh - bh) / 2f, w - mg, by + (chh + bh) / 2f)
                        val ba = min(1f, -sx / (90f * d)) * al
                        glass(c, hb, bh / 2f, ba)
                        glass(c, cb, bh / 2f, ba, 0.10f, Color.argb(120, 255, 69, 58))
                        text(c, ctl.t("Hide"), hb.centerX(), hb.centerY() + 5f * d, 14f * d, Color.WHITE, ba, Paint.Align.CENTER, font)
                        text(c, ctl.t("Clear"), cb.centerX(), cb.centerY() + 5f * d, 14f * d, Color.WHITE, ba, Paint.Align.CENTER, font)
                        if (swipeX.tgt < -100f * d) { hits.add(Hit(hb, "hideGroup", g.pkg)); hits.add(Hit(cb, "clearCard", cd.key)) }
                    }
                    rf.set(left + sx, cy + rise, right + sx, cy + rise + chh)
                    val r = RectF(rf)
                    val showText = i == 0 || e > 0.4f
                    drawCardBody(c, cd, r, al * cardAlpha * (if (i > 0 && e < 0.5f) 0.9f else 1f), if (multi && e < 0.5f) 2 else 3, showText)
                    if (i == 0 || e > 0.7f) hits.add(Hit(r, "card", cd.key + "\n" + g.pkg))
                }
                if (multi && e < 0.5f) {
                    text(c, "${g.cards.size - 1} ${ctl.t("more")}", mg + 18f * d, y + fh + min(n - 1, 2) * 9f * d + 14f * d, 12f * d,
                        Color.argb(0, 255, 255, 255), 0f)
                }
            }
            y += hh + gap * vis
        }
        c.restore()

        // tombol senter & kamera
        val by = h - 96f * d
        val ba = a
        circle(c, mg + 42f * d, by, 28f * d, ba)
        drawIcon(c, R.drawable.ic_a_flashlight, mg + 42f * d, by, 26f * d, if (ctl.torchOn()) Color.parseColor("#FFD60A") else Color.WHITE, ba)
        circle(c, w - mg - 42f * d, by, 28f * d, ba)
        drawCamera(c, w - mg - 42f * d, by, 24f * d, Color.WHITE, ba)
        hits.add(Hit(RectF(mg + 14f * d, by - 28f * d, mg + 70f * d, by + 28f * d), "torch"))
        hits.add(Hit(RectF(w - mg - 70f * d, by - 28f * d, w - mg - 14f * d, by + 28f * d), "camera"))

        // home indicator
        p.color = Color.argb((235f * a).toInt(), 255, 255, 255)
        rf.set(w / 2f - 68f * d, h - 22f * d, w / 2f + 68f * d, h - 18f * d)
        c.drawRoundRect(rf, 3f * d, 3f * d, p)
    }

    private fun drawCamera(c: Canvas, cx: Float, cy: Float, s: Float, col: Int, a: Float) {
        p.color = Color.argb((Color.alpha(col) * a).toInt(), Color.red(col), Color.green(col), Color.blue(col))
        rf.set(cx - s * 0.5f, cy - s * 0.3f, cx + s * 0.5f, cy + s * 0.36f)
        c.drawRoundRect(rf, s * 0.14f, s * 0.14f, p)
        rf.set(cx - s * 0.2f, cy - s * 0.42f, cx + s * 0.12f, cy - s * 0.28f)
        c.drawRoundRect(rf, s * 0.05f, s * 0.05f, p)
        p.color = Color.argb((120f * a).toInt(), 20, 20, 24)
        c.drawCircle(cx, cy + s * 0.03f, s * 0.19f, p)
        p.color = Color.argb((Color.alpha(col) * a).toInt(), Color.red(col), Color.green(col), Color.blue(col))
        c.drawCircle(cx, cy + s * 0.03f, s * 0.12f, p)
    }

    // ================================================================ CONTROL CENTER

    private fun cc(v: Float) = v * (width / 828f)

    private fun tileA(row: Int, pr: Float): Float {
        val q = ((pr * 1.5f) - row * 0.10f).coerceIn(0f, 1f)
        return q * q * (3f - 2f * q)
    }

    private fun ccCircle(c: Canvas, id: String, cx: Float, cy: Float, r: Float, a: Float, on: Boolean, icon: Int, ic: Int? = null, tint: Int = Color.parseColor("#0A84FF"), iconCol: Int = Color.WHITE) {
        val s = if (pressedId == id) 0.93f else 0.82f + 0.18f * a
        c.save()
        c.scale(s, s, cx, cy)
        circle(c, cx, cy, r, a, if (on) tint else 0, 0.16f)
        if (icon != 0) drawIcon(c, icon, cx, cy, r * 1.0f, iconCol, a)
        c.restore()
        hits.add(Hit(RectF(cx - r, cy - r, cx + r, cy + r), id))
    }

    private fun drawControl(c: Canvas, w: Float, h: Float, pr: Float) {
        val sc = w / 828f
        val safeTop = ctl.safeTop()
        c.save()
        val ease = pr * pr * (3f - 2f * pr)
        c.scale(0.94f + 0.06f * ease, 0.94f + 0.06f * ease, w * 0.9f, 0f)

        // baris atas: + dan daya
        var a = tileA(0, pr)
        val ty = cc(76f) + safeTop * 0.35f
        ccCircle(c, "plus", cc(121f), ty, cc(29f), a, false, 0)
        p.color = Color.argb((255f * a).toInt(), 255, 255, 255)
        p.style = Paint.Style.STROKE; p.strokeWidth = cc(4f); p.strokeCap = Paint.Cap.ROUND
        c.drawLine(cc(121f) - cc(11f), ty, cc(121f) + cc(11f), ty, p)
        c.drawLine(cc(121f), ty - cc(11f), cc(121f), ty + cc(11f), p)
        p.style = Paint.Style.FILL
        ccCircle(c, "power", cc(707f), ty, cc(29f), a, false, R.drawable.ic_a_power)
        // garis status
        val sy = cc(244f) + safeTop * 0.35f
        text(c, ctl.carrier(), cc(108f), sy, cc(29f), Color.WHITE, a, Paint.Align.LEFT, font)
        val bat = ctl.battery()
        text(c, "$bat%", cc(648f), sy, cc(29f), Color.WHITE, a, Paint.Align.RIGHT, font)
        rf.set(cc(660f), sy - cc(25f), cc(716f), sy + cc(2f))
        p.color = Color.argb((110f * a).toInt(), 255, 255, 255)
        c.drawRoundRect(rf, cc(8f), cc(8f), p)
        rf.set(cc(660f), sy - cc(25f), cc(660f) + cc(56f) * (bat / 100f), sy + cc(2f))
        p.color = Color.argb((255f * a).toInt(), 255, 255, 255)
        c.drawRoundRect(rf, cc(8f), cc(8f), p)

        val yo = safeTop * 0.35f
        // blok konektivitas
        a = tileA(1, pr)
        rf.set(cc(93f), cc(313f) + yo, cc(397f), cc(590f) + yo)
        glass(c, RectF(rf), cc(56f), a, 0.16f)
        ccCircle(c, "airplane", cc(175f), cc(395f) + yo, cc(55f), a, ctl.airplaneOn(), R.drawable.ic_a_airplane, tint = Color.parseColor("#FF9F0A"))
        ccCircle(c, "hotspot", cc(314f), cc(395f) + yo, cc(55f), a, false, R.drawable.ic_a_hotspot)
        ccCircle(c, "wifi", cc(175f), cc(534f) + yo, cc(55f), a, ctl.wifiOn(), R.drawable.ic_a_wifi)
        ccCircle(c, "data", cc(283f), cc(505f) + yo, cc(25f), a, ctl.dataOn(), R.drawable.ic_a_data, tint = Color.parseColor("#30D158"))
        ccCircle(c, "bt", cc(344f), cc(505f) + yo, cc(25f), a, ctl.btOn(), R.drawable.ic_a_bluetooth)
        ccCircle(c, "vpn", cc(283f), cc(565f) + yo, cc(25f), a, false, 0)
        drawLinkOff(c, cc(283f), cc(565f) + yo, cc(26f), a)
        ccCircle(c, "globe", cc(344f), cc(565f) + yo, cc(25f), a, false, 0)
        drawGlobe(c, cc(344f), cc(565f) + yo, cc(26f), a)

        // blok media
        rf.set(cc(430f), cc(313f) + yo, cc(733f), cc(590f) + yo)
        glass(c, RectF(rf), cc(56f), a, 0.16f)
        rf.set(cc(457f), cc(340f) + yo, cc(561f), cc(445f) + yo)
        glass(c, RectF(rf), cc(20f), a, 0.05f)
        ccCircle(c, "airplay", cc(666f), cc(381f) + yo, cc(28f), a, false, 0)
        drawAirplay(c, cc(666f), cc(381f) + yo, cc(30f), a)
        val mt = ctl.mediaTitle()
        text(c, mt.ifEmpty { ctl.t("Not Playing") }, cc(461f), cc(504f) + yo, cc(27f), Color.WHITE, a, Paint.Align.LEFT, font, cc(250f))
        drawTransport(c, "mediaPrev", cc(495f), cc(568f) + yo, -1, a)
        drawTransport(c, "mediaPlay", cc(583f), cc(568f) + yo, if (ctl.mediaPlaying()) 2 else 0, a)
        drawTransport(c, "mediaNext", cc(666f), cc(568f) + yo, 1, a)

        // baris B
        a = tileA(2, pr)
        ccCircle(c, "rotate", cc(161f), cc(717f) + yo, cc(69f), a, ctl.rotLocked(), if (ctl.rotLocked()) R.drawable.ic_a_lock_rotate_on else R.drawable.ic_a_lock_rotate_off,
            tint = Color.argb(235, 255, 255, 255), iconCol = if (ctl.rotLocked()) Color.parseColor("#FF453A") else Color.WHITE)
        ccCircle(c, "mirror", cc(329f), cc(717f) + yo, cc(69f), a, false, 0)
        drawMirror(c, cc(329f), cc(717f) + yo, cc(46f), a)
        slider(c, "bright", RectF(cc(428f), cc(648f) + yo, cc(566f), cc(953f) + yo), csBright, R.drawable.ic_a_brightness, Color.parseColor("#FFCC00"), a)
        slider(c, "vol", RectF(cc(596f), cc(648f) + yo, cc(734f), cc(953f) + yo), csVol, R.drawable.ic_a_volume_up, Color.rgb(142, 142, 147), a)
        // Focus
        rf.set(cc(93f), cc(818f) + yo, cc(397f), cc(953f) + yo)
        val fr = RectF(rf)
        val fs = if (pressedId == "focus") 0.97f else 1f
        c.save(); c.scale(fs, fs, fr.centerX(), fr.centerY())
        glass(c, fr, cc(68f), a, 0.16f, if (ctl.dndOn()) Color.argb(110, 94, 92, 230) else 0)
        circle(c, cc(160f), cc(885f) + yo, cc(40f), a, if (ctl.dndOn()) Color.argb(235, 94, 92, 230) else 0, 0.12f)
        drawMoon(c, cc(160f), cc(885f) + yo, cc(26f), a)
        text(c, ctl.t("Focus"), cc(219f), cc(895f) + yo, cc(27f), Color.WHITE, a, Paint.Align.LEFT, font)
        drawChevrons(c, cc(307f), cc(885f) + yo, cc(11f), a)
        c.restore()
        hits.add(Hit(fr, "focus"))

        // baris C, D, E
        val cx = floatArrayOf(161f, 329f, 497f, 665f)
        a = tileA(3, pr)
        ccCircle(c, "torch", cc(cx[0]), cc(1053f) + yo, cc(69f), a, ctl.torchOn(), R.drawable.ic_a_flashlight, tint = Color.argb(235, 255, 255, 255), iconCol = if (ctl.torchOn()) Color.rgb(30, 30, 34) else Color.WHITE)
        ccCircle(c, "timer", cc(cx[1]), cc(1053f) + yo, cc(69f), a, false, R.drawable.ic_a_time_out)
        ccCircle(c, "calc", cc(cx[2]), cc(1053f) + yo, cc(69f), a, false, 0)
        drawCalc(c, cc(cx[2]), cc(1053f) + yo, cc(44f), a)
        ccCircle(c, "camera", cc(cx[3]), cc(1053f) + yo, cc(69f), a, false, 0)
        drawCamera(c, cc(cx[3]), cc(1053f) + yo, cc(46f), Color.WHITE, a)
        a = tileA(4, pr)
        ccCircle(c, "qr", cc(cx[0]), cc(1221f) + yo, cc(69f), a, false, 0)
        drawQr(c, cc(cx[0]), cc(1221f) + yo, cc(44f), a)
        ccCircle(c, "record", cc(cx[1]), cc(1221f) + yo, cc(69f), a, false, R.drawable.ic_a_screen_record)
        ccCircle(c, "shazam", cc(cx[2]), cc(1221f) + yo, cc(69f), a, false, 0)
        drawShazam(c, cc(cx[2]), cc(1221f) + yo, cc(44f), a)
        ccCircle(c, "battery", cc(cx[3]), cc(1221f) + yo, cc(69f), a, false, 0)
        drawBattery(c, cc(cx[3]), cc(1221f) + yo, cc(48f), a)
        a = tileA(5, pr)
        ccCircle(c, "hearing", cc(cx[0]), cc(1389f) + yo, cc(69f), a, false, 0)
        drawEar(c, cc(cx[0]), cc(1389f) + yo, cc(44f), a)
        ccCircle(c, "sound", cc(cx[1]), cc(1389f) + yo, cc(69f), a, false, 0)
        drawDotsOff(c, cc(cx[1]), cc(1389f) + yo, cc(44f), a)
        rf.set(cc(429f), cc(1321f) + yo, cc(733f), cc(1457f) + yo)
        val pv = RectF(rf)
        glass(c, pv, cc(68f), a, 0.16f)
        drawPhone(c, cc(497f), cc(1389f) + yo, cc(50f), a)
        text(c, "Privacy", cc(555f), cc(1380f) + yo, cc(27f), Color.WHITE, a, Paint.Align.LEFT, font)
        text(c, "Display", cc(555f), cc(1414f) + yo, cc(27f), Color.WHITE, a, Paint.Align.LEFT, font)
        hits.add(Hit(pv, "privacy"))
        c.restore()

        // home indicator
        p.color = Color.argb((235f * pr).toInt(), 255, 255, 255)
        rf.set(w / 2f - 68f * d, h - 22f * d, w / 2f + 68f * d, h - 18f * d)
        c.drawRoundRect(rf, 3f * d, 3f * d, p)
    }

    private fun slider(c: Canvas, id: String, r: RectF, level: Float, ic: Int, icCol: Int, a: Float) {
        val rad = r.width() / 2f
        val s = if (sliderId == id && csSliderTouch) 1.04f else 0.9f + 0.1f * a
        c.save()
        c.scale(s, s, r.centerX(), r.centerY())
        glass(c, r, rad, a, 0.20f)
        val fh = max(0f, level.coerceIn(0f, 1f)) * r.height()
        val fill = RectF(r.left, r.bottom - fh, r.right, r.bottom)
        path.reset(); path.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.save()
        c.clipPath(path)
        p.color = Color.argb((250f * a).toInt(), 255, 255, 255)
        c.drawRect(fill, p)
        c.restore()
        val iy = r.bottom - rad
        c.save(); c.clipRect(fill); drawIcon(c, ic, r.centerX(), iy, rad * 0.72f, icCol, a); c.restore()
        c.save(); c.clipRect(r.left, r.top, r.right, fill.top); drawIcon(c, ic, r.centerX(), iy, rad * 0.72f, Color.WHITE, a); c.restore()
        c.restore()
        hits.add(Hit(r, "slider:$id"))
    }

    // ---- ikon vektor sederhana (tidak ada di paket ikon)
    private fun pen(w: Float, a: Float): Paint { p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.color = Color.argb((255f * a).toInt(), 255, 255, 255); return p }
    private fun fillPaint(a: Float) { p.style = Paint.Style.FILL; p.color = Color.argb((255f * a).toInt(), 255, 255, 255) }

    private fun drawLinkOff(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.1f, a * 0.6f)
        rf.set(cx - s * 0.46f, cy - s * 0.16f, cx - s * 0.02f, cy + s * 0.16f); c.drawRoundRect(rf, s * 0.16f, s * 0.16f, p)
        rf.set(cx + s * 0.02f, cy - s * 0.16f, cx + s * 0.46f, cy + s * 0.16f); c.drawRoundRect(rf, s * 0.16f, s * 0.16f, p)
        c.drawLine(cx - s * 0.4f, cy - s * 0.4f, cx + s * 0.4f, cy + s * 0.4f, p)
        p.style = Paint.Style.FILL
    }

    private fun drawGlobe(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.09f, a)
        c.drawCircle(cx, cy, s * 0.34f, p)
        rf.set(cx - s * 0.15f, cy - s * 0.34f, cx + s * 0.15f, cy + s * 0.34f); c.drawOval(rf, p)
        c.drawLine(cx - s * 0.34f, cy, cx + s * 0.34f, cy, p)
        p.style = Paint.Style.FILL
    }

    private fun drawAirplay(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.08f, a)
        rf.set(cx - s * 0.32f, cy - s * 0.34f, cx + s * 0.32f, cy + s * 0.3f); c.drawArc(rf, 150f, 240f, false, p)
        rf.set(cx - s * 0.18f, cy - s * 0.2f, cx + s * 0.18f, cy + s * 0.16f); c.drawArc(rf, 150f, 240f, false, p)
        fillPaint(a)
        path.reset(); path.moveTo(cx, cy + s * 0.02f); path.lineTo(cx + s * 0.22f, cy + s * 0.32f); path.lineTo(cx - s * 0.22f, cy + s * 0.32f); path.close()
        c.drawPath(path, p)
    }

    private fun drawTransport(c: Canvas, id: String, cx: Float, cy: Float, dir: Int, a: Float) {
        val s = cc(22f)
        fillPaint(a)
        val sc = if (pressedId == id) 0.9f else 1f
        c.save(); c.scale(sc, sc, cx, cy)
        if (dir == 0) { // play
            path.reset(); path.moveTo(cx - s * 0.8f, cy - s * 1.1f); path.lineTo(cx + s * 1.1f, cy); path.lineTo(cx - s * 0.8f, cy + s * 1.1f); path.close(); c.drawPath(path, p)
        } else if (dir == 2) { // pause
            rf.set(cx - s * 0.9f, cy - s * 1.0f, cx - s * 0.25f, cy + s * 1.0f); c.drawRoundRect(rf, s * 0.15f, s * 0.15f, p)
            rf.set(cx + s * 0.25f, cy - s * 1.0f, cx + s * 0.9f, cy + s * 1.0f); c.drawRoundRect(rf, s * 0.15f, s * 0.15f, p)
        } else {
            val k = if (dir > 0) 1f else -1f
            p.alpha = (200f * a).toInt()
            for (i in 0..1) {
                val o = (i - 0.5f) * s * 1.25f * k
                path.reset(); path.moveTo(cx + o - k * s * 0.6f, cy - s * 0.7f); path.lineTo(cx + o + k * s * 0.6f, cy); path.lineTo(cx + o - k * s * 0.6f, cy + s * 0.7f); path.close()
                c.drawPath(path, p)
            }
        }
        c.restore()
        hits.add(Hit(RectF(cx - cc(40f), cy - cc(40f), cx + cc(40f), cy + cc(40f)), id))
    }

    private fun drawMirror(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.08f, a * 0.7f)
        rf.set(cx - s * 0.42f, cy - s * 0.36f, cx + s * 0.18f, cy + s * 0.12f); c.drawRoundRect(rf, s * 0.08f, s * 0.08f, p)
        pen(s * 0.1f, a)
        rf.set(cx - s * 0.18f, cy - s * 0.14f, cx + s * 0.42f, cy + s * 0.36f); c.drawRoundRect(rf, s * 0.08f, s * 0.08f, p)
        p.style = Paint.Style.FILL
    }

    private fun drawMoon(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        fillPaint(a)
        path.reset(); path.addCircle(cx, cy, s * 0.6f, Path.Direction.CW)
        val cut = Path(); cut.addCircle(cx + s * 0.42f, cy - s * 0.3f, s * 0.55f, Path.Direction.CW)
        path.op(cut, Path.Op.DIFFERENCE)
        c.drawPath(path, p)
    }

    private fun drawChevrons(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.22f, a * 0.8f)
        c.drawLine(cx - s, cy - s * 0.45f, cx, cy - s * 1.25f, p); c.drawLine(cx, cy - s * 1.25f, cx + s, cy - s * 0.45f, p)
        c.drawLine(cx - s, cy + s * 0.45f, cx, cy + s * 1.25f, p); c.drawLine(cx, cy + s * 1.25f, cx + s, cy + s * 0.45f, p)
        p.style = Paint.Style.FILL
    }

    private fun drawCalc(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        fillPaint(a)
        rf.set(cx - s * 0.36f, cy - s * 0.5f, cx + s * 0.36f, cy + s * 0.5f); c.drawRoundRect(rf, s * 0.1f, s * 0.1f, p)
        p.color = Color.argb((140f * a).toInt(), 30, 30, 34)
        rf.set(cx - s * 0.26f, cy - s * 0.4f, cx + s * 0.26f, cy - s * 0.2f); c.drawRect(rf, p)
        for (r in 0..2) for (k in 0..2) c.drawCircle(cx + (k - 1) * s * 0.2f, cy - s * 0.02f + r * s * 0.19f, s * 0.055f, p)
    }

    private fun drawQr(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.09f, a)
        val q = s * 0.5f
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
            c.drawLine(cx + sx * q, cy + sy * q, cx + sx * q, cy + sy * (q - s * 0.22f), p)
            c.drawLine(cx + sx * q, cy + sy * q, cx + sx * (q - s * 0.22f), cy + sy * q, p)
        }
        fillPaint(a)
        for (r in 0..1) for (k in 0..1) c.drawRect(cx - s * 0.2f + k * s * 0.22f, cy - s * 0.2f + r * s * 0.22f, cx - s * 0.06f + k * s * 0.22f, cy - s * 0.06f + r * s * 0.22f, p)
    }

    private fun drawShazam(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.16f, a)
        rf.set(cx - s * 0.3f, cy - s * 0.4f, cx + s * 0.08f, cy + s * 0.0f); c.drawArc(rf, 90f, 270f, false, p)
        rf.set(cx - s * 0.08f, cy + s * 0.0f, cx + s * 0.3f, cy + s * 0.4f); c.drawArc(rf, 270f, 270f, false, p)
        c.drawLine(cx - s * 0.12f, cy + s * 0.12f, cx + s * 0.12f, cy - s * 0.12f, p)
        p.style = Paint.Style.FILL
    }

    private fun drawBattery(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.07f, a * 0.8f)
        rf.set(cx - s * 0.5f, cy - s * 0.22f, cx + s * 0.44f, cy + s * 0.22f); c.drawRoundRect(rf, s * 0.12f, s * 0.12f, p)
        fillPaint(a)
        rf.set(cx - s * 0.42f, cy - s * 0.14f, cx - s * 0.18f, cy + s * 0.14f); c.drawRoundRect(rf, s * 0.06f, s * 0.06f, p)
    }

    private fun drawEar(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.1f, a)
        rf.set(cx - s * 0.28f, cy - s * 0.46f, cx + s * 0.28f, cy + s * 0.12f); c.drawArc(rf, 160f, 270f, false, p)
        c.drawLine(cx + s * 0.28f, cy - s * 0.17f, cx + s * 0.14f, cy + s * 0.3f, p)
        rf.set(cx - s * 0.06f, cy + s * 0.24f, cx + s * 0.2f, cy + s * 0.5f); c.drawArc(rf, 0f, 140f, false, p)
        p.style = Paint.Style.FILL
    }

    private fun drawDotsOff(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        fillPaint(a)
        for (r in -1..1) for (k in -1..1) c.drawCircle(cx + k * s * 0.26f, cy + r * s * 0.26f, s * 0.05f, p)
        pen(s * 0.09f, a)
        c.drawLine(cx - s * 0.42f, cy - s * 0.42f, cx + s * 0.42f, cy + s * 0.42f, p)
        p.style = Paint.Style.FILL
    }

    private fun drawPhone(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        pen(s * 0.08f, a)
        rf.set(cx - s * 0.26f, cy - s * 0.48f, cx + s * 0.26f, cy + s * 0.48f); c.drawRoundRect(rf, s * 0.1f, s * 0.1f, p)
        fillPaint(a)
        rf.set(cx - s * 0.08f, cy - s * 0.42f, cx + s * 0.08f, cy - s * 0.38f); c.drawRect(rf, p)
        rf.set(cx - s * 0.2f, cy + s * 0.3f, cx + s * 0.2f, cy + s * 0.4f); c.drawRect(rf, p)
    }

    // ================================================================ SENTUH

    private fun hitAt(x: Float, y: Float): Hit? {
        for (i in hits.indices.reversed()) if (hits[i].r.contains(x, y)) return hits[i]
        return null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (progress < 0.6f && !closing) return true
        if (vt == null) vt = VelocityTracker.obtain()
        vt?.addMovement(e)
        val slop = 10f * d
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; mode0 = 0
                downHit = hitAt(e.x, e.y)
                val dh = downHit
                if (mode == 1) {
                    pressedId = dh?.id ?: ""
                    if (dh != null && dh.id.startsWith("slider:")) { sliderId = dh.id.substring(7); mode0 = 4; csSliderTouch = true; setSlider(e.y); }
                } else if (swipeOpen && (dh == null || (dh.id != "hideGroup" && dh.id != "clearCard"))) {
                    swipeOpen = false; swipeX.tgt = 0f
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                val dy = e.y - downY
                if (mode0 == 0 && (abs(dx) > slop || abs(dy) > slop)) {
                    val dh = downHit
                    mode0 = if (mode == 0 && dh != null && dh.id == "card" && abs(dx) > abs(dy) && dx < 0f) 1
                    else if (mode == 0 && maxScroll > 0f && abs(dy) > abs(dx) && dh != null && dh.id != "torch" && dh.id != "camera" && e.y < height - 130f * d) 2
                    else if (dy < 0f && abs(dy) > abs(dx)) 3 else 0
                    if (mode0 == 1) {
                        swipeKey = dh!!.ref.substringBefore("\n"); swipeOpen = false
                    }
                    if (mode0 != 0) pressedId = ""
                }
                when (mode0) {
                    1 -> { val sx = (dx).coerceIn(-w2(), 0f); swipeX.v = sx; swipeX.tgt = sx; swipeX.vel = 0f }
                    2 -> { scrollY = (scrollY - (e.y - lastY)).coerceIn(0f, maxScroll) }
                    3 -> {
                        pulling = true; closing = false
                        val f = (1f + dy / (height * 0.45f)).coerceIn(0f, 1f)
                        prog.v = f * 100f; prog.tgt = prog.v; prog.vel = 0f
                    }
                    4 -> setSlider(e.y)
                }
                lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.computeCurrentVelocity(1000)
                val vy = vt?.yVelocity ?: 0f
                vt?.recycle(); vt = null
                val up = e.actionMasked == MotionEvent.ACTION_UP
                when (mode0) {
                    1 -> {
                        if (swipeX.v < -w2() * 0.8f) { ctl.clear(swipeKey ?: ""); swipeX.tgt = 0f; swipeKey = null }
                        else if (swipeX.v < -70f * d) { swipeX.tgt = -176f * d; swipeOpen = true }
                        else { swipeX.tgt = 0f }
                    }
                    3 -> { pulling = false; if (progress < 0.72f || vy < -900f * d) close() else open() }
                    4 -> csSliderTouch = false
                    0 -> if (up) tap(e.x, e.y)
                }
                pressedId = ""
                mode0 = 0
                invalidate()
            }
        }
        return true
    }

    private var lastY = 0f
    private fun w2() = width * 0.55f

    private fun setSlider(y: Float) {
        val h = hits.firstOrNull { it.id == "slider:$sliderId" } ?: return
        val f = ((h.r.bottom - y) / h.r.height()).coerceIn(0f, 1f)
        if (sliderId == "bright") { csBright = f; ctl.setBrightness(f) } else { csVol = f; ctl.setVolume(f) }
    }

    fun setSliders(b: Float, v: Float) { if (!csSliderTouch) { csBright = b; csVol = v } }

    private fun tap(x: Float, y: Float) {
        val h = hitAt(x, y)
        if (mode == 1) {
            if (h == null) { close(); return }
            haptic()
            ctl.act(h.id, this)
            return
        }
        if (h == null) { if (swipeOpen) { swipeOpen = false; swipeX.tgt = 0f } else if (y < height * 0.12f || y > height - 120f * d) close(); return }
        haptic()
        when (h.id) {
            "card" -> {
                val key = h.ref.substringBefore("\n")
                val pkg = h.ref.substringAfter("\n")
                val g = groups[pkg]
                if (g != null && g.cards.size > 1 && g.exp.tgt < 50f) { g.exp.tgt = 100f }
                else { groups[pkg]?.cards?.firstOrNull { it.key == key }?.let { ctl.openCard(it) }; close() }
            }
            "less" -> groups[h.ref]?.exp?.tgt = 0f
            "clearGroup" -> groups[h.ref]?.cards?.forEach { ctl.clear(it.key) }
            "hideGroup" -> { hiddenPkgs.add(h.ref); swipeX.tgt = 0f; swipeKey = null; swipeOpen = false }
            "clearCard" -> { ctl.clear(h.ref); swipeX.tgt = 0f; swipeKey = null; swipeOpen = false }
            "unhide" -> hiddenPkgs.clear()
            "enableAccess" -> { ctl.openAccessSettings(); close() }
            "torch" -> ctl.act("torch", this)
            "camera" -> ctl.act("camera", this)
        }
    }

    private fun haptic() { if (ctl.haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
}

/** Mengelola jendela panel, tangkapan layar latar, dan semua aksi/status sistem. */
class PanelController(
    private val svc: AccessibilityService,
    private val cfg: Cfg,
    private val wm: WindowManager
) {
    private val h = Handler(Looper.getMainLooper())
    private val d = svc.resources.displayMetrics.density
    private val am = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var view: PanelView? = null
    private var torch = false
    private var torchId: String? = null
    private var st = BooleanArray(8)
    private var media: MediaController? = null
    private var bright = 0.5f
    private var batt = 50
    private var carrierS = ""
    private var cached = 0L

    val isOpen get() = view != null

    fun t(s: String): String = Lang.tr(s, cfg)
    fun locale(): Locale = if (Lang.isEnglish(cfg)) Locale.ENGLISH else Locale("id", "ID")
    fun haptics() = cfg.haptic
    fun safeTop(): Float = svc.resources.getDimensionPixelSize(svc.resources.getIdentifier("status_bar_height", "dimen", "android")).toFloat().coerceAtLeast(24f * d)

    // ------------------------------------------------------------------ tarikan

    fun begin(right: Boolean) {
        if (view != null) return
        val v = PanelView(svc, if (right) 1 else 0, this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        v.isFocusable = true
        v.isFocusableInTouchMode = true
        v.onGone = { if (view === v) removeNow() }
        // saat ditarik jendela tidak boleh menelan sentuhan; baru bisa disentuh setelah terbuka penuh
        v.onOpened = { if (view === v) setTouchable(v, true) }
        v.onClosing = { if (view === v) setTouchable(v, false) }
        winLp = lp
        try { wm.addView(v, lp) } catch (_: Throwable) { return }
        view = v
        h.removeCallbacks(watchdog)
        h.postDelayed(watchdog, 400)
        refreshState()
        v.setSliders(bright, volumeLevel())
        capture(v)
    }

    fun drag(dy: Float) {
        val v = view ?: return
        val hgt = svc.resources.displayMetrics.heightPixels.toFloat()
        v.setPull((dy - 20f * d) / (hgt * 0.42f))
    }

    fun release(vy: Float) { view?.releasePull(vy) }

    fun remove() { removeNow() }

    private var winLp: WindowManager.LayoutParams? = null

    private fun setTouchable(v: PanelView, on: Boolean) {
        val l = winLp ?: return
        val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        l.flags = if (on) l.flags and f.inv() else l.flags or f
        runCatching { wm.updateViewLayout(v, l) }
        if (on) runCatching { v.requestFocus() }
    }

    /** jaring pengaman: panel yang macet (tarikan tak selesai / penutupan tak tuntas) dibuang agar layar tidak terkunci */
    private val watchdog = object : Runnable {
        override fun run() {
            val v = view ?: return
            val now = SystemClock.uptimeMillis()
            if (v.isPulling && now - v.lastPullT > 900) v.releasePull(0f)
            if (v.closeT != 0L && !v.opened && now - v.closeT > 1500) { removeNow(); return }
            if (!v.opened && v.closeT == 0L && now - v.lastPullT > 6000) { removeNow(); return }
            h.postDelayed(this, 400)
        }
    }

    private fun removeNow() {
        h.removeCallbacks(watchdog)
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    // ------------------------------------------------------------------ latar

    private fun capture(v: PanelView) {
        if (Build.VERSION.SDK_INT < 30) { v.beginReady(); return }
        var fin = false
        val fire: (Bitmap?) -> Unit = { full ->
            if (!fin) {
                fin = true
                if (view === v) {
                    if (full != null) {
                        try {
                            v.sharp = Bitmap.createScaledBitmap(full, max(1, full.width / 2), max(1, full.height / 2), true)
                            val t1 = Bitmap.createScaledBitmap(full, max(8, full.width / 8), max(8, full.height / 8), true)
                            v.blur = Bitmap.createScaledBitmap(t1, max(6, t1.width / 3), max(6, t1.height / 3), true)
                            if (t1 !== v.blur) t1.recycle()
                        } catch (_: Throwable) {
                        }
                    }
                    v.beginReady()
                }
                full?.recycle()
            }
        }
        h.postDelayed({ if (!fin) fire(null) }, 200)
        shoot(fire)
    }

    @android.annotation.TargetApi(30)
    private fun shoot(cb: (Bitmap?) -> Unit) {
        try {
            svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    var out: Bitmap? = null
                    try {
                        val hb = r.hardwareBuffer
                        val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                        if (hw != null) { out = hw.copy(Bitmap.Config.ARGB_8888, false); hw.recycle() }
                        hb.close()
                    } catch (_: Throwable) {
                    }
                    cb(out)
                }

                override fun onFailure(errorCode: Int) { cb(null) }
            })
        } catch (_: Throwable) { cb(null) }
    }

    // ------------------------------------------------------------------ notifikasi

    fun listenerOn(): Boolean = IslandSources.listener != null

    fun openAccessSettings() { go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

    private val avatarCache = HashMap<String, Bitmap?>()

    private fun lastMessage(ex: android.os.Bundle): String {
        try {
            val lines = ex.getCharSequenceArray(android.app.Notification.EXTRA_TEXT_LINES)
            if (lines != null && lines.isNotEmpty()) return lines.last().toString()
        } catch (_: Throwable) {}
        try {
            val msgs = ex.getParcelableArray(android.app.Notification.EXTRA_MESSAGES)
            val b = msgs?.lastOrNull() as? android.os.Bundle
            val t = b?.getCharSequence("text")
            if (t != null) return t.toString()
        } catch (_: Throwable) {}
        return ""
    }

    fun notifs(): List<NCard> {
        val l = IslandSources.listener ?: return emptyList()
        val arr: Array<StatusBarNotification> = try { l.activeNotifications ?: return emptyList() } catch (_: Throwable) { return emptyList() }
        val pm = svc.packageManager
        // ringkasan grup hanya dipakai bila grup itu tidak punya anak
        val groupsWithChildren = HashSet<String>()
        for (s in arr) {
            val n = s.notification ?: continue
            if ((n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) == 0) groupsWithChildren.add(s.packageName + "|" + (n.group ?: ""))
        }
        val out = ArrayList<NCard>()
        for (s in arr.sortedByDescending { it.postTime }.take(60)) {
            val n = s.notification ?: continue
            if (s.packageName == svc.packageName) continue
            val ongoing = (n.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0
            if (ongoing && (n.flags and android.app.Notification.FLAG_NO_CLEAR) != 0) continue
            val isSummary = (n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0
            if (isSummary && groupsWithChildren.contains(s.packageName + "|" + (n.group ?: ""))) continue
            val ex = n.extras ?: continue
            val title = ex.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: ""
            var text = (ex.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString() ?: ""
            if (text.isEmpty()) text = lastMessage(ex)
            if (text.isEmpty()) text = n.tickerText?.toString() ?: ""
            if (title.isEmpty() && text.isEmpty()) continue
            val app = try { pm.getApplicationLabel(pm.getApplicationInfo(s.packageName, 0)).toString() } catch (_: Throwable) { s.packageName }
            val icon = iconOf(s.packageName)
            val ak = s.key + "|" + s.postTime
            val av = avatarCache.getOrPut(ak) { try { n.getLargeIcon()?.loadDrawable(svc)?.let { toBmp(it) } } catch (_: Throwable) { null } }
            out.add(NCard(s.key, s.packageName, app, title, text, s.postTime, icon, av, n.contentIntent))
        }
        if (avatarCache.size > 120) avatarCache.clear()
        return out
    }

    private val iconCache = HashMap<String, Bitmap?>()
    private fun iconOf(pkg: String): Bitmap? = iconCache.getOrPut(pkg) {
        try { toBmp(svc.packageManager.getApplicationIcon(pkg)) } catch (_: Throwable) { null }
    }

    private fun toBmp(dr: android.graphics.drawable.Drawable): Bitmap? {
        val s = (96 * d / 2f).toInt().coerceIn(48, 144)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        dr.setBounds(0, 0, s, s)
        dr.draw(c)
        return b
    }

    fun clear(key: String) {
        runCatching { IslandSources.listener?.cancelNotification(key) }
    }

    fun openCard(c: NCard) {
        try { c.pi?.send() } catch (_: Throwable) {
            svc.packageManager.getLaunchIntentForPackage(c.pkg)?.let { go(it) }
        }
    }

    // ------------------------------------------------------------------ status sistem

    fun refreshState() {
        val now = System.currentTimeMillis()
        if (now - cached < 400) return
        cached = now
        try {
            val wf = svc.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            st[0] = wf.isWifiEnabled
        } catch (_: Throwable) {}
        try {
            val bm = svc.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            st[1] = bm.adapter?.isEnabled == true
        } catch (_: Throwable) {}
        st[2] = try { Settings.Global.getInt(svc.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 } catch (_: Throwable) { false }
        st[3] = try { Settings.System.getInt(svc.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0 } catch (_: Throwable) { false }
        st[4] = try {
            (svc.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        } catch (_: Throwable) { false }
        st[5] = try { Settings.Global.getInt(svc.contentResolver, "mobile_data", 1) == 1 } catch (_: Throwable) { true }
        bright = try { Settings.System.getInt(svc.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f } catch (_: Throwable) { 0.5f }
        batt = try { (svc.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } catch (_: Throwable) { 50 }
        carrierS = try {
            val n = (svc.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager).networkOperatorName
            if (n.isNullOrEmpty()) "" else n
        } catch (_: Throwable) { "" }
        media = try {
            val msm = svc.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            msm.getActiveSessions(ComponentName(svc, IslandNotifService::class.java)).firstOrNull()
        } catch (_: Throwable) { null }
        view?.setSliders(bright, volumeLevel())
    }

    fun wifiOn() = st[0]
    fun btOn() = st[1]
    fun airplaneOn() = st[2]
    fun rotLocked() = st[3]
    fun dndOn() = st[4]
    fun dataOn() = st[5]
    fun torchOn() = torch
    fun battery() = batt
    fun carrier(): String {
        val wf = if (st[0]) " Wi-Fi" else ""
        return (if (carrierS.isEmpty()) "" else carrierS) + wf
    }

    fun mediaTitle(): String = try { media?.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: "" } catch (_: Throwable) { "" }
    fun mediaPlaying(): Boolean = try { media?.playbackState?.state == PlaybackState.STATE_PLAYING } catch (_: Throwable) { false }

    private fun volumeLevel(): Float {
        val m = max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) / m.toFloat()
    }

    fun setVolume(f: Float) {
        val m = max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, (f * m).toInt().coerceIn(0, m), 0) }
    }

    fun setBrightness(f: Float) {
        try {
            if (Settings.System.canWrite(svc)) {
                Settings.System.putInt(svc.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(svc.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (f * 255f).toInt().coerceIn(1, 255))
            } else {
                go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + svc.packageName)))
            }
        } catch (_: Throwable) {}
    }

    // ------------------------------------------------------------------ aksi

    private fun go(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { svc.startActivity(i) } catch (_: Throwable) {}
    }

    private fun toggleTorch() {
        try {
            val cm = svc.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            if (torchId == null) {
                torchId = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            }
            val id = torchId ?: return
            torch = !torch
            cm.setTorchMode(id, torch)
        } catch (_: Throwable) { torch = false }
    }

    private fun mediaKey(code: Int) {
        try {
            val tc = media?.transportControls ?: return
            when (code) { 0 -> if (mediaPlaying()) tc.pause() else tc.play(); -1 -> tc.skipToPrevious(); 1 -> tc.skipToNext() }
        } catch (_: Throwable) {}
    }

    fun act(id: String, v: PanelView) {
        var close = true
        when (id) {
            "wifi" -> go(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS))
            "airplane" -> go(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
            "hotspot" -> go(Intent("android.settings.TETHER_SETTINGS"))
            "data" -> go(Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS))
            "bt" -> go(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            "vpn" -> go(Intent(Settings.ACTION_VPN_SETTINGS))
            "globe" -> go(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            "rotate" -> {
                close = false
                try {
                    if (Settings.System.canWrite(svc)) {
                        val cur = Settings.System.getInt(svc.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
                        Settings.System.putInt(svc.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (cur == 1) 0 else 1)
                        cached = 0; refreshState()
                    } else { close = true; go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + svc.packageName))) }
                } catch (_: Throwable) {}
            }
            "mirror" -> go(Intent(Settings.ACTION_CAST_SETTINGS))
            "focus" -> {
                close = false
                try {
                    val nm = svc.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (nm.isNotificationPolicyAccessGranted) {
                        nm.setInterruptionFilter(if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL)
                            NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
                        cached = 0; refreshState()
                    } else { close = true; go(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                } catch (_: Throwable) {}
            }
            "torch" -> { close = false; toggleTorch() }
            "timer" -> go(Intent(AlarmClock.ACTION_SHOW_TIMERS))
            "calc" -> go(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR))
            "camera", "qr" -> go(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            "record" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            "shazam" -> svc.packageManager.getLaunchIntentForPackage("com.shazam.android")?.let { go(it) }
            "battery" -> go(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            "hearing" -> go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "sound" -> go(Intent(Settings.ACTION_SOUND_SETTINGS))
            "privacy" -> go(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            "airplay" -> go(Intent(Settings.Panel.ACTION_VOLUME))
            "plus" -> svc.packageManager.getLaunchIntentForPackage(svc.packageName)?.let { go(it) }
            "power" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            "mediaPrev" -> { close = false; mediaKey(-1) }
            "mediaPlay" -> { close = false; mediaKey(0) }
            "mediaNext" -> { close = false; mediaKey(1) }
            else -> close = false
        }
        if (close) v.close()
    }
}
