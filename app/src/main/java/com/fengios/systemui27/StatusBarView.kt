package com.fengios.systemui27

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Interpolator pegas (damped spring) seperti animasi Dynamic Island. */
class Spring(private val zeta: Float = 0.62f, private val w: Float = 16f) : TimeInterpolator {
    private val wd = w * sqrt(1f - zeta * zeta)
    override fun getInterpolation(t: Float): Float {
        if (t >= 1f) return 1f
        if (t <= 0f) return 0f
        val e = exp(-zeta * w * t)
        return 1f - e * (cos(wd * t) + (zeta * w / wd) * sin(wd * t))
    }
}

/** Satu View untuk seluruh status bar: ikon PNG dari paket user, jam Inter (mirip SF Pro), animasi per elemen. */
class StatusBarView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    // ---- gaya (bisa diatur user) ----
    var animate = true
    var island = true
    var islandW = 126f
    var islandH = 37f
    var islandTop = 11f
    var timeSize = 17f
    var showTime = true
    var batScale = 1f
    var showNet = true
    var iconScale = 1f
    var iconGap = 7f
    var timeDx = 0f
    var iconsDx = 0f
    var rowDy = 0f
    var percentInside = true

    // ---- data ----
    var statusH = dp(48f)
    var signal = 4          // 0..4, -1 = tanpa SIM
    var signal2 = -2        // -2 = satu SIM, -1 = slot 2 kosong, 0..4 = SIM kedua
    var netType = ""
    var wifi = 0            // 0 = mati, 1..3 = level
    var battery = 100
    var charging = false
    var powerSave = false
    var iconColor = Color.WHITE
    var bgColor = Color.TRANSPARENT
    var landscape = false
    var silent = false
    var dnd = false
    var loc = false
    var airplane = false
    var bt = false
    var vpn = false

    private var prevTime = ""
    private var timeT = 1f
    var timeText = "9:41"
        set(v) {
            if (v != field) {
                prevTime = field
                field = v
                timeT = if (animate && width > 0) 0f else 1f
                invalidate()
            }
        }

    fun applyCfg(c: Cfg) {
        animate = c.anim
        island = c.island
        islandW = c.islandW.toFloat(); islandH = c.islandH.toFloat(); islandTop = c.islandTop.toFloat()
        timeSize = c.timeSize.toFloat()
        showTime = c.showTime
        batScale = c.batSize / 100f
        showNet = c.showNet
        iconScale = c.iconScale / 100f
        iconGap = c.iconGap.toFloat()
        timeDx = c.timeDx.toFloat(); iconsDx = c.iconsDx.toFloat(); rowDy = c.rowDy.toFloat()
        percentInside = c.percentInside
        invalidate()
    }

    /** tarikan jari dari gesture status bar (px); kembali dengan pegas */
    var pull = 0f
        set(v) { field = v; invalidate() }
    private var pullAnim: ValueAnimator? = null

    fun pullBy(px: Float) {
        pullAnim?.cancel()
        pull = px
    }

    fun springBack() {
        pullAnim?.cancel()
        pullAnim = run(pull, 0f, 600, Spring(0.5f, 15f)) { pull = it }
    }

    /** Ulang animasi masuk (status bar turun dengan pegas). */
    fun replayEnter() {
        enterT = 0f
        invalidate()
    }

    // ---- animasi per elemen ----
    private val N = 9 // 0 silent,1 dnd,2 loc,3 air,4 bt,5 vpn,6 wifi,7 net,8 signal
    private val pres = FloatArray(N)
    private var inited = false
    private var lastNs = 0L
    private var shownPct = 100f
    private var enterT = 0f
    private val appear = Spring(0.72f, 15f)
    private val enterSpr = Spring(0.78f, 15f)

    private fun target(i: Int): Boolean = when (i) {
        0 -> silent
        1 -> dnd
        2 -> loc
        3 -> airplane
        4 -> bt
        5 -> vpn
        6 -> wifi > 0
        7 -> showNet && netType.isNotEmpty() && wifi <= 0
        else -> !airplane
    }

    private fun step(): Boolean {
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 0f else ((now - lastNs) / 1e9f).coerceAtMost(0.05f)
        lastNs = now
        var busy = false
        for (i in 0 until N) {
            val t = if (target(i)) 1f else 0f
            if (!inited || !animate) pres[i] = t
            else if (pres[i] < t) pres[i] = min(t, pres[i] + dt / 0.40f)
            else if (pres[i] > t) pres[i] = max(t, pres[i] - dt / 0.28f)
            if (pres[i] != t) busy = true
        }
        if (!inited || !animate) {
            shownPct = battery.toFloat()
            if (!animate) enterT = 1f
        } else {
            val diff = battery - shownPct
            if (kotlin.math.abs(diff) < 0.2f) shownPct = battery.toFloat()
            else { shownPct += diff * (1f - exp(-dt * 6f)); busy = true }
            if (enterT < 1f) { enterT = min(1f, enterT + dt / 0.75f); busy = true }
        }
        if (timeT < 1f) { timeT = min(1f, timeT + dt / 0.26f); busy = true }
        inited = true
        return busy
    }

    /** bentuk kemunculan: pegas saat muncul, mulus saat hilang */
    private fun eased(i: Int): Float {
        val p = pres[i]
        return if (target(i)) appear.getInterpolation(p) else p * p * (3f - 2f * p)
    }

    // ---- Dynamic Island (semua aktivitas, termasuk pengisian daya) ----
    val isl = IslandEngine(this, resources.let {
        try { it.getFont(R.font.inter_semibold) } catch (_: Throwable) { Typeface.create("sans-serif-medium", Typeface.BOLD) }
    })

    private fun run(from: Float, to: Float, ms: Long, ip: TimeInterpolator, set: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = ip
            addUpdateListener { set(from + (to - from) * (it.animatedValue as Float)) }
            start()
        }

    /** Animasi "mengisi daya": island melebar (pegas), persen di kiri, baterai hijau/merah terisi di kanan. */
    fun playCharge(pct: Int) {
        val a = isl.obtain(IslandType.CHARGE)
        a.src = "sys"; a.pct = pct; a.red = pct <= 20; a.exp = false
        a.endAt = SystemClock.uptimeMillis() + 3000L
        isl.commit(a, true)
    }

    init {
        // isi aktivitas "pengisian daya": persen di kiri, baterai terisi di kanan (tampilan sama seperti sebelumnya)
        isl.chargeDraw = { c, a, l, r, cy, al, sc ->
            val w = width.toFloat()
            val iW = dp(islandW)
            val iL = (w - iW) / 2
            val iR = iL + iW
            val lcx = (l + iL) / 2
            tp.textSize = dp(timeSize) * 0.86f
            tp.color = Color.WHITE; tp.alpha = (255 * al).toInt()
            val fm = tp.fontMetrics
            c.save(); c.scale(sc, sc, lcx, cy)
            c.drawText("${a.pct}%", lcx, cy - (fm.ascent + fm.descent) / 2, tp)
            c.restore()
            tp.alpha = 255

            val tt = ((SystemClock.uptimeMillis() - a.startedAt - 220L) / 750f).coerceIn(0f, 1f)
            val fill = a.pct.coerceIn(0, 100) / 100f * (1f - Math.pow((1f - tt).toDouble(), 3.2).toFloat())
            val bh = dp(15f)
            val bw = bh * 97f / 45f
            val rcx = (iR + r) / 2
            c.save(); c.scale(sc, sc, rcx, cy)
            drawBattery(
                c, rcx - bw / 2, cy, bh, a.pct, true, false, Color.WHITE, false,
                frac = fill, fillOverride = if (a.red) red else green, boltOverlay = true, a = (255 * al).toInt()
            )
            c.restore()
        }
    }

    // ---- cat & aset ----
    private val green = Color.parseColor("#34C759")
    private val yellow = Color.parseColor("#FFCC00")
    private val red = Color.parseColor("#FF3B30")

    private val font: Typeface = try {
        resources.getFont(R.font.inter_semibold)
    } catch (_: Throwable) {
        Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = font
        fontFeatureSettings = "case"
        letterSpacing = -0.01f
    }
    private val np = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT; typeface = font
        letterSpacing = -0.01f
    }
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT; typeface = font
        letterSpacing = -0.03f
    }
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()
    private val clip = Path()
    private val moon = Path()
    private val boltVec: Drawable = resources.getDrawable(R.drawable.ic_bolt, context.theme).mutate()

    private val cache = HashMap<String, Bitmap>()
    private fun bmp(name: String): Bitmap? {
        cache[name]?.let { return it }
        val id = resources.getIdentifier(name, "drawable", context.packageName)
        if (id == 0) return null
        val b = BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply { inScaled = false })
        if (b != null) cache[name] = b
        return b
    }

    private var lastTint = 1
    private var lastFilter: PorterDuffColorFilter? = null
    private fun img(c: Canvas, name: String, x: Float, y: Float, w: Float, h: Float, tint: Int?, a: Int = 255) {
        val b = bmp(name) ?: return
        dst.set(x, y, x + w, y + h)
        if (tint == null) pic.colorFilter = null
        else {
            if (lastFilter == null || lastTint != tint) {
                lastFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN); lastTint = tint
            }
            pic.colorFilter = lastFilter
        }
        pic.alpha = a.coerceIn(0, 255)
        c.drawBitmap(b, null, dst, pic)
    }

    private fun lum(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    /** Gambar baterai iOS memakai border dari paket + isi dihitung presisi. */
    private fun drawBattery(
        c: Canvas, x: Float, cy: Float, h: Float, pct: Int, chg: Boolean, ps: Boolean,
        color: Int, inside: Boolean, frac: Float = -1f, fillOverride: Int = 0, boltOverlay: Boolean = false, a: Int = 255
    ) {
        val w = h * 97f / 45f
        val sx = w / 97f
        val top = cy - h / 2
        img(c, "ic_battery_border_white", x, top, w, h, color, a)

        if (chg && !inside && fillOverride == 0 && !boltOverlay) {
            val n = ((pct + 5) / 10).coerceIn(0, 10)
            val nm = if (lum(color) >= 0.5f) "ic_battery_green_$n" else "ic_battery_green_dark_$n"
            img(c, nm, x, top, w, h, null, a)
            return
        }

        val f = if (frac >= 0f) frac else pct.coerceIn(0, 100) / 100f
        val fillColor = when {
            fillOverride != 0 -> fillOverride
            chg -> green
            ps -> yellow
            pct <= 20 -> red
            else -> color
        }
        // iOS 27: badan baterai tanpa garis tepi; isi mengisi seluruh badan (trek redup di PNG), kepala berbentuk segmen lingkaran
        val l = x + 0.5f * sx
        val r = x + 87.3f * sx
        val t = top
        val b = top + 45f * sx
        val fr = l + (r - l) * f
        if (f > 0f) {
            clip.reset()
            clip.addRoundRect(RectF(l, t, r, b), 12.24f * sx, 12.24f * sx, Path.Direction.CW)
            c.save()
            c.clipPath(clip)
            p.color = fillColor
            p.alpha = a.coerceIn(0, 255)
            c.drawRect(l, t, fr, b, p)
            c.restore()
        }
        if (f >= 0.98f) {
            // kepala ikut padat saat penuh (seperti acuan iOS 27)
            val cx0 = x + 90.9f * sx
            val sag = 4.68f * sx
            val chord = 13.32f * sx
            val rad = (chord * chord / 4f + sag * sag) / (2f * sag)
            val cyb = top + 22.5f * sx
            val ccx = cx0 + sag - rad
            val th = Math.toDegrees(Math.asin((chord / 2f / rad).toDouble())).toFloat()
            clip.reset()
            clip.arcTo(RectF(ccx - rad, cyb - rad, ccx + rad, cyb + rad), -th, 2f * th)
            clip.close()
            p.color = fillColor
            p.alpha = a.coerceIn(0, 255)
            c.drawPath(clip, p)
        }
        if (boltOverlay) img(c, "icon_charging_white", x, top, w, h, null, a)

        if (inside) {
            val s = pct.coerceIn(0, 100).toString()
            bp.textSize = 27f * sx * batScale
            val fm = bp.fontMetrics
            val ty = cy - (fm.ascent + fm.descent) / 2
            val showBolt = chg && pct < 100
            val boltW = 12f * sx * batScale
            val boltH = 19f * sx * batScale
            val g = 2f * sx
            val tw = bp.measureText(s)
            val contentW = tw + if (showBolt) boltW + g else 0f
            val sxStart = (l + r) / 2 - contentW / 2
            val inverse = if (lum(fillColor) > 0.5f) Color.BLACK else Color.WHITE
            fun content(col: Int) {
                bp.color = col
                bp.alpha = a.coerceIn(0, 255)
                var tx = sxStart
                if (showBolt) {
                    boltVec.setBounds(
                        Math.round(sxStart), Math.round(cy - boltH / 2),
                        Math.round(sxStart + boltW), Math.round(cy + boltH / 2)
                    )
                    boltVec.setTint(col); boltVec.alpha = a.coerceIn(0, 255); boltVec.draw(c)
                    tx += boltW + g
                }
                c.drawText(s, tx, ty, bp)
            }
            c.save(); c.clipRect(x, top, fr, top + h); content(inverse); c.restore()
            c.save(); c.clipRect(fr, top, x + w, top + h); content(color); c.restore()
        }
    }

    /** Gambar ikon dengan skala/alpha animasi di sekitar pusatnya. */
    private inline fun pop(c: Canvas, i: Int, cx: Float, cy: Float, body: (Int) -> Unit) {
        val e = eased(i)
        val al = (255 * (pres[i] * 1.6f).coerceIn(0f, 1f)).toInt()
        c.save()
        c.scale(e.coerceAtLeast(0f), e.coerceAtLeast(0f), cx, cy)
        body(al)
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        val busy = step()
        val w = width.toFloat()
        val ent = if (animate) enterSpr.getInterpolation(enterT) else 1f
        val layer = ent < 0.999f
        if (layer) c.saveLayerAlpha(0f, 0f, w, height.toFloat(), (255 * ent.coerceIn(0f, 1f)).toInt())
        if (Color.alpha(bgColor) > 0) {
            p.color = bgColor
            c.drawRect(0f, 0f, w, statusH, p)
        }
        c.save()
        c.translate(0f, -dp(22f) * (1f - ent) + pull)
        drawContent(c, w)
        c.restore()
        if (layer) c.restore()
        if (busy) postInvalidateOnAnimation()
    }

    /** lebar tambahan island saat mengembang (total, kedua sisi) */
    private fun sm01(x: Float) = x.coerceIn(0f, 1f)

    private fun islandExt(w: Float, iW: Float) = minOf(dp(124f), (w - iW) * 0.5f - dp(12f))

    private fun drawContent(c: Canvas, w: Float) {
        val showIsland = island && !landscape
        val iTop = dp(islandTop)
        val iH = dp(islandH)
        val iW = dp(islandW)
        val cy = (if (showIsland) iTop + iH / 2 else statusH / 2) + dp(rowDy)
        val iL = (w - iW) / 2
        val iR = iL + iW
        // Island (semua aktivitas) digambar dulu; tepinya yang sedang beranimasi (pegas) dipakai agar
        // jam di kiri dan ikon di kanan ikut bergeser sinkron, real-time.
        if (showIsland) isl.draw(c, w, iTop, iH, iW)
        val shiftL = if (showIsland) max(0f, (isl.curW - iW) / 2f) else 0f
        val shiftR = if (showIsland) shiftL + isl.sideExtra else 0f
        val leftEnd0 = if (showIsland) iL else w * 0.38f
        val rightStart0 = if (showIsland) iR else w * 0.62f
        val leftEnd = leftEnd0 - shiftL
        val rightStart = rightStart0 + shiftR
        // saat island membuka lebar (expanded) elemen status bar memudar
        val fade = if (showIsland) isl.elementFade else 1f
        // ikon jaringan & Wi-Fi tersembunyi saat island melebar (khusus animasi status bar aktif)
        val wide = if (showIsland && animate) sm01((isl.curW - iW) / dp(36f)) else 0f
        val fadeLayer = fade < 0.995f
        if (fadeLayer) c.saveLayerAlpha(0f, 0f, w, statusH + dp(4f), (255 * fade.coerceIn(0f, 1f)).toInt())

        val hh = dp(15f) * iconScale
        val gap = dp(iconGap)

        // ================= kiri: jam + senyap + fokus + lokasi =================
        tp.textSize = dp(timeSize)
        val tw = if (showTime) tp.measureText(if (prevTime.length > timeText.length) prevTime else timeText) else 0f
        val bellW = hh * 1.02f
        val moonW = hh * 0.8f
        val locH = hh * 0.85f
        val locW = locH * 34f / 33f
        val lw = floatArrayOf(bellW, moonW, locW)
        var ltotal = tw
        for (i in 0..2) ltotal += (lw[i] + (if (showTime || ltotal > 0f) gap else 0f)) * pres[i].coerceIn(0f, 1f)
        val lcx0 = (if (landscape) dp(28f) + ltotal / 2 else leftEnd0 / 2) + dp(timeDx)
        val lcx = (if (landscape) dp(28f) + ltotal / 2 else leftEnd / 2) + dp(timeDx)
        val lx0 = lcx0 - ltotal / 2
        // geser mengikuti island, tapi tidak keluar dari tepi layar
        var lx = maxOf(lcx - ltotal / 2, minOf(lx0, dp(8f)))
        val lxStart = lx

        if (showTime) {
            tp.color = iconColor
            val tfm = tp.fontMetrics
            val ty = cy - (tfm.ascent + tfm.descent) / 2
            val tx = lx + tw / 2
            if (timeT < 1f) {
                tp.alpha = (255 * (1f - timeT)).toInt()
                c.drawText(prevTime, tx, ty - dp(5f) * timeT, tp)
                tp.alpha = (255 * timeT).toInt()
                c.drawText(timeText, tx, ty + dp(5f) * (1f - timeT), tp)
                tp.alpha = 255
            } else {
                tp.alpha = 255
                c.drawText(timeText, tx, ty, tp)
            }
            lx += tw
        }
        for (i in 0..2) {
            val f = pres[i].coerceIn(0f, 1f)
            if (f <= 0f) continue
            val pad = if (showTime || lx > lxStart + 0.5f) gap * f else 0f
            lx += pad
            val cxm = lx + lw[i] * f / 2
            val top = cy - hh / 2
            val full = lw[i]
            pop(c, i, cxm, cy) { al ->
                val x0 = cxm - full / 2
                when (i) {
                    0 -> { // bel + garis miring (senyap)
                        val sz = hh * 1.08f
                        c.saveLayer(x0 - dp(3f), cy - hh, x0 + full + dp(3f), cy + hh, null)
                        img(c, "ic_notification", cxm - sz / 2, cy - sz / 2, sz, sz, iconColor, al)
                        sp.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                        sp.strokeWidth = dp(3.6f) * iconScale
                        c.drawLine(x0 + full * 0.06f, top + hh * 0.04f, x0 + full * 0.94f, top + hh * 0.96f, sp)
                        sp.xfermode = null
                        sp.color = iconColor; sp.alpha = al
                        sp.strokeWidth = dp(1.7f) * iconScale
                        c.drawLine(x0 + full * 0.06f, top + hh * 0.04f, x0 + full * 0.94f, top + hh * 0.96f, sp)
                        c.restore()
                    }
                    1 -> { // bulan (Fokus / Jangan Ganggu)
                        val r = full / 2
                        moon.reset()
                        moon.addCircle(cxm, cy, r, Path.Direction.CW)
                        val cut = Path()
                        cut.addCircle(cxm + r * 0.55f, cy - r * 0.45f, r * 0.82f, Path.Direction.CW)
                        moon.op(cut, Path.Op.DIFFERENCE)
                        p.color = iconColor; p.alpha = al
                        c.drawPath(moon, p)
                    }
                    else -> img(c, "ic_location", x0, cy - locH / 2, locW, locH, iconColor, al)
                }
            }
            lx += lw[i] * f
        }

        // ================= kanan: bluetooth, VPN, sinyal/pesawat, wifi/jaringan, baterai =================
        np.textSize = hh * 0.82f
        val nfm = np.fontMetrics
        val ny = cy - (nfm.ascent + nfm.descent) / 2
        val btH = hh * 0.95f
        val btW = btH * 22f / 35f
        val airH = hh * 0.85f
        val airW = airH * 45f / 38f
        val vpnTxtW = np.measureText("VPN") * 0.82f
        val vpnW = vpnTxtW + dp(8f)
        val sigW = hh * 70f / 45f
        val wifiW = hh * 64f / 45f
        val batW = hh * 97f / 45f
        val netW = if (netType.isNotEmpty()) np.measureText(netType) else 0f
        val pctOut = if (!percentInside) "$battery%" else ""
        val pctW = if (pctOut.isNotEmpty()) np.measureText(pctOut) + dp(2f) else 0f

        fun cl(i: Int) = pres[i].coerceIn(0f, 1f)
        var total = batW + pctW
        total += (btW + gap) * cl(4)
        total += (vpnW + gap) * cl(5)
        total += (sigW + gap) * cl(8)
        total += (airW + gap) * cl(3)
        total += (wifiW + gap) * cl(6)
        total += (netW + gap) * cl(7)
        val cx0 = (if (landscape) w - dp(28f) - total / 2 else (rightStart0 + w) / 2) + dp(iconsDx)
        val cx = (if (landscape) w - dp(28f) - total / 2 else (rightStart + w) / 2) + dp(iconsDx)
        // geser mengikuti island, tapi tidak keluar dari tepi layar
        var x = minOf(cx - total / 2, maxOf(cx0 - total / 2, w - dp(8f) - total))

        // bluetooth
        if (cl(4) > 0f) {
            val cxm = x + btW * cl(4) / 2
            pop(c, 4, cxm, cy) { al -> img(c, "ic_bluetooth", cxm - btW / 2, cy - btH / 2, btW, btH, iconColor, al) }
            x += (btW + gap) * cl(4)
        }
        // VPN
        if (cl(5) > 0f) {
            val cxm = x + vpnW * cl(5) / 2
            pop(c, 5, cxm, cy) { al ->
                val ph = hh * 0.74f
                p.color = iconColor; p.alpha = al
                c.drawRoundRect(cxm - vpnW / 2, cy - ph / 2, cxm + vpnW / 2, cy + ph / 2, ph * 0.3f, ph * 0.3f, p)
                np.color = if (lum(iconColor) > 0.5f) Color.BLACK else Color.WHITE
                np.alpha = al
                np.textAlign = Paint.Align.CENTER
                np.textSize = hh * 0.82f * 0.82f
                val f2 = np.fontMetrics
                c.drawText("VPN", cxm, cy - (f2.ascent + f2.descent) / 2, np)
                np.textAlign = Paint.Align.LEFT
                np.textSize = hh * 0.82f
            }
            x += (vpnW + gap) * cl(5)
        }
        // sinyal (1 atau 2 SIM) / tanpa SIM
        val top = cy - hh / 2
        if (cl(8) > 0f) {
            val cxm = x + sigW * cl(8) / 2
            pop(c, 8, cxm, cy) { al0 ->
                val al = (al0 * (1f - wide)).toInt()
                val sx0 = cxm - sigW / 2
                if (signal2 > -2) {
                    img(c, "ic_dual_wave_background_white", sx0, top, sigW, hh, iconColor, al)
                    if (signal >= 0) img(c, "ic_wave_1_${signal.coerceIn(0, 4)}", sx0, top, sigW, hh, iconColor, al)
                    if (signal2 >= 0) img(c, "ic_wave_2_${signal2.coerceIn(0, 4)}", sx0, top, sigW, hh, iconColor, al)
                } else if (signal < 0) {
                    img(c, "ic_wave_nosim", sx0, top, sigW, hh, iconColor, al)
                } else {
                    img(c, "ic_wave_4", sx0, top, sigW, hh, iconColor, min(al, 90))
                    if (signal in 1..4) img(c, "ic_wave_$signal", sx0, top, sigW, hh, iconColor, al)
                }
            }
            x += (sigW + gap) * cl(8)
        }
        // pesawat
        if (cl(3) > 0f) {
            val cxm = x + airW * cl(3) / 2
            pop(c, 3, cxm, cy) { al -> img(c, "ic_setting_airplane", cxm - airW / 2, cy - airH / 2, airW, airH, iconColor, al) }
            x += (airW + gap) * cl(3)
        }
        // wifi
        if (cl(6) > 0f) {
            val cxm = x + wifiW * cl(6) / 2
            pop(c, 6, cxm, cy) { al0 ->
                val al = (al0 * (1f - wide)).toInt()
                val wx = cxm - wifiW / 2
                img(c, "sb_wifi_3", wx, top, wifiW, hh, iconColor, min(al, 90))
                img(c, "sb_wifi_${wifi.coerceIn(1, 3)}", wx, top, wifiW, hh, iconColor, al)
            }
            x += (wifiW + gap) * cl(6)
        }
        // jenis jaringan (5G / LTE)
        if (cl(7) > 0f) {
            val cxm = x + netW * cl(7) / 2
            pop(c, 7, cxm, cy) { al0 ->
                val al = (al0 * (1f - wide)).toInt()
                np.color = iconColor; np.alpha = al
                np.textAlign = Paint.Align.CENTER
                c.drawText(netType, cxm, ny, np)
                np.textAlign = Paint.Align.LEFT
            }
            x += (netW + gap) * cl(7)
        }
        if (pctOut.isNotEmpty()) {
            np.color = iconColor; np.alpha = 255
            c.drawText(pctOut, x, ny, np)
            x += pctW
        }
        drawBattery(c, x, cy, hh, battery, charging, powerSave, iconColor, percentInside, frac = shownPct.coerceIn(0f, 100f) / 100f)
        if (fadeLayer) c.restore()
    }
}
