package com.fengios.systemui27

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Menggambar isi tiap aktivitas: compact, minimal, expanded. Semua ikon digambar dengan vektor (tanpa aset tambahan). */
class IslandPainter(ctx: Context, private val font: Typeface, private val eng: IslandEngine) {
    private val res = ctx.resources
    private val d = ctx.resources.displayMetrics.density
    private fun dp(x: Float) = x * d
    private fun sm(x: Float) = x.coerceIn(0f, 1f)

    private val GREEN = Color.parseColor("#30D158")
    private val ORANGE = Color.parseColor("#FF9F0A")
    private val RED = Color.parseColor("#FF453A")
    private val BLUE = Color.parseColor("#0A84FF")
    private val GRAY = Color.parseColor("#9A9AA0")
    private val LIGHT = Color.parseColor("#D1D1D6")
    private val PINK = Color.parseColor("#FF5E87")
    private val WHITE = Color.WHITE

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; letterSpacing = -0.01f }
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val clp = Path()
    private val rf = RectF()
    private val src = Rect()
    private val whiteFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)

    // konteks gambar saat ini
    private var L = 0f
    private var T = 0f
    private var R = 0f
    private var B = 0f
    private var AL = 1f
    private var NOW = 0L
    private var REG = false

    private fun setC(pt: Paint, c: Int, a: Float) {
        pt.color = c
        pt.alpha = (Color.alpha(c) * a.coerceIn(0f, 1f)).toInt()
    }

    private fun lerpC(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    // ------------------------------------------------------------------ ukuran

    /** lebar sayap compact (dp, per sisi) */
    fun wing(a: Act): Float = when (a.type) {
        IslandType.MUSIC -> 52f
        IslandType.CALL_IN -> 56f
        IslandType.CALL -> 72f
        IslandType.TIMER -> 66f
        IslandType.STOPWATCH -> 70f
        IslandType.NAV -> 66f
        IslandType.REC_SCREEN -> 64f
        IslandType.REC_VOICE -> 58f
        IslandType.DOWNLOAD -> 60f
        IslandType.SILENT -> 68f
        IslandType.CHARGE -> 62f
        IslandType.AIRPODS -> 62f
        IslandType.MESSAGE -> 56f
    }

    private fun msgBody(a: Act, maxW: Float): List<Pair<String, Boolean>> {
        val size = dp(16f)
        if (!a.full || a.lines.size <= 1) return wrap(a.text, size, maxW, if (a.full) 10 else 3).map { it to true }
        val out = ArrayList<Pair<String, Boolean>>()
        a.lines.forEachIndexed { i, s ->
            val last = i == a.lines.size - 1
            for (ln in wrap(s, size, maxW, if (last) 6 else 2)) out.add(ln to last)
        }
        return if (out.size > 10) out.subList(out.size - 10, out.size) else out
    }

    private fun picHeight(a: Act, maxW: Float): Float {
        val b = a.pic ?: return 0f
        val h = maxW * b.height / max(1, b.width)
        return h.coerceIn(dp(90f), if (a.full) dp(300f) else dp(180f))
    }

    /** banner ringkas pesan: avatar + nama + maksimal 2 baris isi */
    private fun bannerLines(a: Act, w: Float): List<String> {
        val tx = dp(18f) + dp(22f) * 2 + dp(12f)
        return wrap(a.text, dp(15f), w - tx - dp(18f), 2)
    }

    private fun msgHeight(a: Act, w: Float): Float {
        if (a.stage == 0) return dp(62f) + max(1, bannerLines(a, w).size) * dp(21f) + dp(8f)
        val maxW = w - dp(36f)
        val body = msgBody(a, maxW)
        var h = dp(96f) + max(1, body.size) * dp(21f) + dp(8f)
        if (a.pic != null) h += picHeight(a, maxW) + dp(10f)
        if (a.canReply) h += dp(12f) + dp(46f)
        return h + dp(16f)
    }

    fun expHeight(a: Act, iH: Float, w: Float = 0f): Float {
        if (a.type == IslandType.MESSAGE && w > 0f) return msgHeight(a, w) + max(0f, iH - dp(37f))
        val base = when (a.type) {
            IslandType.MUSIC -> 174f
            IslandType.CALL_IN, IslandType.CALL -> 106f
            IslandType.TIMER, IslandType.STOPWATCH -> 98f
            IslandType.NAV -> 118f
            IslandType.REC_SCREEN -> 98f
            IslandType.REC_VOICE -> 98f
            IslandType.DOWNLOAD -> 110f
            IslandType.MESSAGE -> 114f
            IslandType.AIRPODS -> 102f
            else -> 98f
        }
        return dp(base) + max(0f, iH - dp(37f))
    }

    // ------------------------------------------------------------------ helper teks & bentuk

    private fun txt(c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int, a: Float,
                    align: Paint.Align = Paint.Align.LEFT, maxW: Float = 0f): Float {
        tp.textSize = size; tp.textAlign = align; setC(tp, color, a)
        var str = s
        if (maxW > 0f && tp.measureText(str) > maxW) {
            val n = tp.breakText(str, true, max(0f, maxW - tp.measureText("…")), null)
            str = str.substring(0, max(0, n)).trimEnd() + "…"
        }
        val fm = tp.fontMetrics
        c.drawText(str, x, cy - (fm.ascent + fm.descent) / 2f, tp)
        return tp.measureText(str)
    }

    private fun wrap(s: String, size: Float, maxW: Float, maxLines: Int): List<String> {
        tp.textSize = size
        val out = ArrayList<String>()
        var rest = s.replace('\n', ' ').trim()
        while (rest.isNotEmpty() && out.size < maxLines) {
            val n = tp.breakText(rest, true, maxW, null)
            if (n >= rest.length) { out.add(rest); rest = ""; break }
            var cut = rest.lastIndexOf(' ', n)
            if (cut <= 0) cut = n
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty() && out.isNotEmpty()) {
            val last = out.removeAt(out.size - 1)
            out.add(last.trimEnd().dropLast(if (last.length > 1) 1 else 0) + "…")
        }
        return out
    }

    private fun fmt(ms: Long, pad: Boolean = false): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else if (pad) String.format(Locale.US, "%02d:%02d", m, sec)
        else String.format(Locale.US, "%d:%02d", m, sec)
    }

    private inline fun glyph(c: Canvas, cx: Float, cy: Float, s: Float, rot: Float = 0f, body: () -> Unit) {
        c.save(); c.translate(cx, cy)
        if (rot != 0f) c.rotate(rot)
        c.scale(s, s)
        body()
        c.restore()
    }

    private fun wave(c: Canvas, x0: Float, cy: Float, n: Int, bw: Float, gp: Float, maxH: Float,
                     colorOf: (Int) -> Int, a: Float, amp: Float) {
        val t = NOW / 1000f
        for (i in 0 until n) {
            val ph = t * (3.1f + (i % 3) * 0.8f) + i * 1.37f
            val k = 0.3f + 0.7f * abs(sin(ph) * cos(ph * 0.43f + i))
            val h = max(bw, maxH * k * amp)
            val x = x0 + i * (bw + gp)
            rf.set(x, cy - h / 2f, x + bw, cy + h / 2f)
            setC(p, colorOf(i), a)
            c.drawRoundRect(rf, bw / 2f, bw / 2f, p)
        }
    }

    private fun ring(c: Canvas, cx: Float, cy: Float, rad: Float, w: Float, frac: Float, col: Int, a: Float) {
        sp.strokeWidth = w
        setC(sp, col, a * 0.28f)
        c.drawCircle(cx, cy, rad, sp)
        if (frac > 0.003f) {
            setC(sp, col, a)
            rf.set(cx - rad, cy - rad, cx + rad, cy + rad)
            c.drawArc(rf, -90f, 360f * frac.coerceIn(0f, 1f), false, sp)
        }
    }

    private fun reg(id: String, l: Float, t: Float, r: Float, b: Float) {
        if (REG) eng.regions.add(Region(id, RectF(l, t, r, b)))
    }

    private fun roundBmp(c: Canvas, bm: Bitmap, l: Float, t: Float, r: Float, b: Float, rad: Float, a: Float, tintWhite: Boolean = false) {
        val bw = bm.width
        val bh = bm.height
        val s = min(bw, bh)
        src.set((bw - s) / 2, (bh - s) / 2, (bw + s) / 2, (bh + s) / 2)
        rf.set(l, t, r, b)
        clp.rewind(); clp.addRoundRect(rf, rad, rad, Path.Direction.CW)
        c.save(); c.clipPath(clp)
        pic.alpha = (255 * a.coerceIn(0f, 1f)).toInt()
        pic.colorFilter = if (tintWhite) whiteFilter else null
        c.drawBitmap(bm, src, rf, pic)
        pic.colorFilter = null
        c.restore()
    }

    // ------------------------------------------------------------------ ikon vektor

    // ikon dari aset user (PNG putih/abu): ikon telepon, lonceng senyap, AirPods
    private val iconCache = HashMap<Int, Bitmap?>()
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun iconBmp(id: Int): Bitmap? =
        iconCache.getOrPut(id) { try { BitmapFactory.decodeResource(res, id) } catch (_: Throwable) { null } }

    /** gambar ikon PNG muat dalam kotak size x size; col != null = diwarnai (SRC_IN) */
    private fun drawIcon(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, col: Int?, a: Float, rot: Float = 0f, wScale: Float = 1f) {
        val bm = iconBmp(id) ?: return
        val k = size / max(bm.width, bm.height).toFloat()
        c.save()
        c.translate(cx, cy)
        if (rot != 0f) c.rotate(rot)
        c.scale(k * wScale, k)
        iconPaint.colorFilter = if (col != null) PorterDuffColorFilter(col, PorterDuff.Mode.SRC_IN) else null
        iconPaint.alpha = (255f * a.coerceIn(0f, 1f)).toInt()
        c.drawBitmap(bm, -bm.width / 2f, -bm.height / 2f, iconPaint)
        iconPaint.colorFilter = null
        iconPaint.alpha = 255
        c.restore()
    }

    /** rot sekitar 0 = gagang diturunkan (tombol tolak/akhiri); selain itu telepon biasa, rot dipakai untuk getar */
    private fun handset(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float, rot: Float) {
        if (abs(rot) < 45f) drawIcon(c, com.fengios.systemui27.R.drawable.ic_phone_down, cx, cy, size * 1.12f, col, a)
        else drawIcon(c, com.fengios.systemui27.R.drawable.ic_phone, cx, cy, size * 0.98f, col, a, rot + 135f)
    }

    private fun mic(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(p, col, a)
            rf.set(-0.26f, -0.8f, 0.26f, 0.18f); c.drawRoundRect(rf, 0.26f, 0.26f, p)
            setC(sp, col, a); sp.strokeWidth = 0.13f
            rf.set(-0.5f, -0.34f, 0.5f, 0.56f); c.drawArc(rf, 0f, 180f, false, sp)
            c.drawLine(0f, 0.56f, 0f, 0.82f, sp)
        }
    }

    /** lonceng: slash 0 = bunyi, 1 = senyap (transisi silang-pudar antara dua ikon) */
    private fun bell(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float, rot: Float, slash: Float) {
        val sl = slash.coerceIn(0f, 1f)
        if (sl < 0.99f) drawIcon(c, com.fengios.systemui27.R.drawable.ic_a_sound_on, cx, cy, size * 1.02f, col, a * (1f - sl), rot)
        if (sl > 0.01f) drawIcon(c, com.fengios.systemui27.R.drawable.ic_a_sound_off, cx, cy, size * 1.02f, col, a * sl, rot)
    }

    private fun arrowDown(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(sp, col, a); sp.strokeWidth = 0.2f
            c.drawLine(0f, -0.62f, 0f, 0.4f, sp)
            path.rewind(); path.moveTo(-0.42f, 0.0f); path.lineTo(0f, 0.44f); path.lineTo(0.42f, 0.0f)
            c.drawPath(path, sp)
            c.drawLine(-0.48f, 0.78f, 0.48f, 0.78f, sp)
        }
    }

    private fun stopwatch(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float, secs: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(sp, col, a); sp.strokeWidth = 0.15f
            c.drawCircle(0f, 0.12f, 0.62f, sp)
            sp.strokeWidth = 0.2f
            c.drawLine(-0.14f, -0.74f, 0.14f, -0.74f, sp)
            c.save(); c.rotate(secs * 6f, 0f, 0.12f)
            sp.strokeWidth = 0.13f
            c.drawLine(0f, 0.12f, 0f, -0.32f, sp)
            c.restore()
        }
    }

    private fun earbuds(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        drawIcon(c, com.fengios.systemui27.R.drawable.ic_airpods_pro, cx, cy, size * 1.08f, null, a)
    }

    private fun headphones(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(sp, col, a); sp.strokeWidth = 0.16f
            rf.set(-0.68f, -0.74f, 0.68f, 0.62f); c.drawArc(rf, 180f, 180f, false, sp)
            setC(p, col, a)
            rf.set(-0.86f, -0.02f, -0.46f, 0.62f); c.drawRoundRect(rf, 0.16f, 0.16f, p)
            rf.set(0.46f, -0.02f, 0.86f, 0.62f); c.drawRoundRect(rf, 0.16f, 0.16f, p)
        }
    }

    private fun note(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(p, col, a)
            c.drawCircle(-0.28f, 0.5f, 0.26f, p)
            rf.set(-0.08f, -0.62f, 0.08f, 0.5f); c.drawRect(rf, p)
            path.rewind(); path.moveTo(0.08f, -0.62f); path.cubicTo(0.5f, -0.5f, 0.6f, -0.2f, 0.52f, 0.1f)
            path.lineTo(0.4f, 0.0f); path.cubicTo(0.44f, -0.2f, 0.34f, -0.34f, 0.08f, -0.4f); path.close()
            c.drawPath(path, p)
        }
    }

    private fun check(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(sp, col, a); sp.strokeWidth = 0.2f
            path.rewind(); path.moveTo(-0.5f, 0.05f); path.lineTo(-0.12f, 0.42f); path.lineTo(0.55f, -0.4f)
            c.drawPath(path, sp)
        }
    }

    private fun person(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(p, col, a)
            c.drawCircle(0f, -0.3f, 0.32f, p)
            rf.set(-0.6f, 0.1f, 0.6f, 0.9f); c.drawArc(rf, 180f, 180f, true, p)
        }
    }

    private fun playGlyph(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(p, col, a)
            path.rewind(); path.moveTo(-0.5f, -0.78f); path.lineTo(0.8f, 0f); path.lineTo(-0.5f, 0.78f); path.close()
            c.drawPath(path, p)
            setC(sp, col, a); sp.strokeWidth = 0.12f; c.drawPath(path, sp)
        }
    }

    private fun pauseGlyph(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(p, col, a)
            rf.set(-0.5f, -0.7f, -0.14f, 0.7f); c.drawRoundRect(rf, 0.1f, 0.1f, p)
            rf.set(0.14f, -0.7f, 0.5f, 0.7f); c.drawRoundRect(rf, 0.1f, 0.1f, p)
        }
    }

    private fun skipGlyph(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float, forward: Boolean) {
        glyph(c, cx, cy, size / 1.7f) {
            if (!forward) c.scale(-1f, 1f)
            setC(p, col, a); setC(sp, col, a); sp.strokeWidth = 0.1f
            path.rewind(); path.moveTo(-0.85f, -0.6f); path.lineTo(-0.05f, 0f); path.lineTo(-0.85f, 0.6f); path.close()
            c.drawPath(path, p); c.drawPath(path, sp)
            path.rewind(); path.moveTo(-0.05f, -0.6f); path.lineTo(0.75f, 0f); path.lineTo(-0.05f, 0.6f); path.close()
            c.drawPath(path, p); c.drawPath(path, sp)
        }
    }

    private fun xGlyph(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(sp, col, a); sp.strokeWidth = 0.2f
            c.drawLine(-0.5f, -0.5f, 0.5f, 0.5f, sp); c.drawLine(0.5f, -0.5f, -0.5f, 0.5f, sp)
        }
    }

    private fun arrowUp(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(p, col, a)
            path.rewind(); path.moveTo(0f, -0.85f); path.lineTo(0.7f, 0.75f); path.lineTo(0f, 0.38f); path.lineTo(-0.7f, 0.75f); path.close()
            c.drawPath(path, p)
        }
    }

    private fun bolt(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, a: Float) {
        glyph(c, cx, cy, size / 1.7f) {
            setC(p, col, a)
            path.rewind(); path.moveTo(0.15f, -0.85f); path.lineTo(-0.55f, 0.15f); path.lineTo(-0.05f, 0.15f)
            path.lineTo(-0.2f, 0.85f); path.lineTo(0.55f, -0.18f); path.lineTo(0.05f, -0.18f); path.close()
            c.drawPath(path, p)
        }
    }

    // ------------------------------------------------------------------ gambar kecil

    private fun avatar(c: Canvas, cx: Float, cy: Float, r: Float, a: Act, al: Float) {
        val bm = a.art
        if (bm != null) {
            roundBmp(c, bm, cx - r, cy - r, cx + r, cy + r, r, al)
            return
        }
        p.shader = LinearGradient(cx, cy - r, cx, cy + r, Color.parseColor("#A7ADB5"), Color.parseColor("#6D737B"), Shader.TileMode.CLAMP)
        p.alpha = (255 * al).toInt()
        c.drawCircle(cx, cy, r, p)
        p.shader = null
        val words = a.title.trim().split(' ', '\u00A0').filter { it.isNotEmpty() }
        val letters = words.take(2).mapNotNull { w -> w.firstOrNull { ch -> ch.isLetter() } }.joinToString("").uppercase(Locale.getDefault())
        if (letters.isEmpty()) person(c, cx, cy + r * 0.05f, r * 1.25f, Color.argb(235, 255, 255, 255), al)
        else txt(c, letters, cx, cy, r * 0.82f, WHITE, al, Paint.Align.CENTER)
    }

    private fun artTile(c: Canvas, a: Act, l: Float, t: Float, s: Float, rad: Float, al: Float) {
        val bm = a.art
        if (bm != null) { roundBmp(c, bm, l, t, l + s, t + s, rad, al); return }
        val acc = if (a.accent != 0) a.accent else PINK
        p.shader = LinearGradient(l, t, l + s, t + s, lerpC(acc, WHITE, 0.25f), lerpC(acc, Color.BLACK, 0.35f), Shader.TileMode.CLAMP)
        p.alpha = (255 * al).toInt()
        rf.set(l, t, l + s, t + s)
        c.drawRoundRect(rf, rad, rad, p)
        p.shader = null
        note(c, l + s / 2f, t + s / 2f, s * 0.5f, WHITE, al)
    }

    private fun appBadge(c: Canvas, a: Act, cx: Float, cy: Float, s: Float, al: Float) {
        val bm = a.appIcon ?: return
        setC(p, Color.BLACK, al)
        rf.set(cx - s / 2f - dp(1.5f), cy - s / 2f - dp(1.5f), cx + s / 2f + dp(1.5f), cy + s / 2f + dp(1.5f))
        c.drawRoundRect(rf, s * 0.3f, s * 0.3f, p)
        roundBmp(c, bm, cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f, s * 0.26f, al)
    }

    private fun navIcon(c: Canvas, a: Act, cx: Float, cy: Float, s: Float, al: Float) {
        val bm = a.art
        if (bm != null) {
            if (a.artMask) roundBmp(c, bm, cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f, 0f, al, true)
            else roundBmp(c, bm, cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f, s * 0.22f, al)
        } else arrowUp(c, cx, cy, s * 0.9f, BLUE, al)
    }

    private fun accent(a: Act) = if (a.accent != 0) a.accent else PINK

    private fun ringerColor(a: Act) = if (a.ringer == 2) WHITE else ORANGE

    private fun ringerText(a: Act) = when (a.ringer) { 0 -> "Senyap"; 1 -> "Getar"; else -> "Dering" }

    // ------------------------------------------------------------------ COMPACT

    fun compact(c: Canvas, a: Act, l: Float, t: Float, r: Float, b: Float, al: Float, now: Long) {
        NOW = now; AL = al; REG = false
        val cy = (t + b) / 2f
        val x0 = l + dp(14f)
        val x1 = r - dp(14f)
        val tm = now / 1000f
        val fs = dp(14.5f)
        when (a.type) {
            IslandType.MUSIC -> {
                val s = dp(24f)
                artTile(c, a, x0, cy - s / 2f, s, dp(6f), al)
                wave(c, x1 - (4 * dp(3f) + 3 * dp(2.2f)), cy, 4, dp(3f), dp(2.2f), dp(18f), { accent(a) }, al, if (a.playing) 1f else 0.14f)
            }
            IslandType.CALL_IN -> {
                val shake = sin(tm * 16f) * 9f * (0.5f + 0.5f * sin(tm * 3f))
                handset(c, x0 + dp(9f), cy, dp(18f), GREEN, al, -135f + shake)
                wave(c, x1 - (5 * dp(3f) + 4 * dp(2.2f)), cy, 5, dp(3f), dp(2.2f), dp(18f), { GREEN }, al, 0.55f + 0.45f * sin(tm * 5f))
            }
            IslandType.CALL -> {
                handset(c, x0 + dp(8f), cy, dp(16f), GREEN, al, -135f)
                txt(c, fmt(a.counter()), x0 + dp(22f), cy, fs, GREEN, al)
                wave(c, x1 - (7 * dp(2.6f) + 6 * dp(2f)), cy, 7, dp(2.6f), dp(2f), dp(18f),
                    { i -> lerpC(GREEN, ORANGE, i / 6f) }, al, 0.9f)
            }
            IslandType.TIMER -> {
                val frac = if (a.totalMs > 0) (a.counter().toFloat() / a.totalMs).coerceIn(0f, 1f) else 0f
                ring(c, x0 + dp(10f), cy, dp(8.6f), dp(2.6f), frac, ORANGE, al)
                txt(c, fmt(a.counter()), x1, cy, fs, ORANGE, al, Paint.Align.RIGHT)
            }
            IslandType.STOPWATCH -> {
                stopwatch(c, x0 + dp(10f), cy, dp(19f), ORANGE, al, (a.counter() / 1000f))
                txt(c, fmt(a.counter()), x1, cy, fs, ORANGE, al, Paint.Align.RIGHT)
            }
            IslandType.NAV -> {
                navIcon(c, a, x0 + dp(11f), cy, dp(23f), al)
                val w = (wing(a) - 28f).coerceAtLeast(30f)
                txt(c, a.short.ifEmpty { a.sub }, x1, cy, fs, WHITE, al, Paint.Align.RIGHT, dp(w))
            }
            IslandType.REC_SCREEN -> {
                val pulse = 0.55f + 0.45f * sin(tm * 5f)
                setC(p, RED, al * pulse); c.drawCircle(x0 + dp(8f), cy, dp(5.5f), p)
                txt(c, fmt(a.counter(), true), x1, cy, fs, RED, al, Paint.Align.RIGHT)
            }
            IslandType.REC_VOICE -> {
                mic(c, x0 + dp(8f), cy, dp(17f), RED, al)
                wave(c, x1 - (5 * dp(3f) + 4 * dp(2.2f)), cy, 5, dp(3f), dp(2.2f), dp(18f), { RED }, al, 0.9f)
            }
            IslandType.DOWNLOAD -> {
                val cx = x0 + dp(11f)
                if (a.done) { setC(p, GREEN, al); c.drawCircle(cx, cy, dp(10.5f), p); check(c, cx, cy, dp(13f), Color.BLACK, al) }
                else { ring(c, cx, cy, dp(9.4f), dp(2.4f), a.progress.coerceAtLeast(0f), BLUE, al); arrowDown(c, cx, cy, dp(11f), BLUE, al) }
                val s = if (a.done) "Selesai" else "${(a.progress.coerceAtLeast(0f) * 100).toInt()}%"
                txt(c, s, x1, cy, fs, WHITE, al, Paint.Align.RIGHT)
            }
            IslandType.SILENT -> {
                val age = (now - a.startedAt) / 1000f
                val col = ringerColor(a)
                val rot = if (a.ringer == 2) sin(age * 34f) * 16f * (1f - sm(age / 0.9f)) else 0f
                val slash = if (a.ringer == 2) 0f else sm((age - 0.05f) / 0.35f)
                bell(c, x0 + dp(10f), cy, dp(19f), col, al, rot, slash)
                txt(c, ringerText(a), x1, cy, dp(15f), col, al, Paint.Align.RIGHT)
            }
            IslandType.AIRPODS -> {
                if (a.sub == "hp") headphones(c, x0 + dp(10f), cy, dp(20f), WHITE, al) else earbuds(c, x0 + dp(10f), cy, dp(20f), WHITE, al)
                if (a.battery >= 0) txt(c, "${a.battery}%", x1, cy, fs, GREEN, al, Paint.Align.RIGHT)
                else check(c, x1 - dp(8f), cy, dp(14f), GREEN, al)
            }
            IslandType.MESSAGE -> {
                avatar(c, x0 + dp(11f), cy, dp(11f), a, al)
                val bm = a.appIcon
                if (bm != null) roundBmp(c, bm, x1 - dp(20f), cy - dp(10f), x1, cy + dp(10f), dp(5f), al)
                else { setC(p, GREEN, al); c.drawCircle(x1 - dp(6f), cy, dp(5f), p) }
            }
            IslandType.CHARGE -> Unit
        }
    }

    // ------------------------------------------------------------------ MINIMAL

    fun minimal(c: Canvas, a: Act, cx: Float, cy: Float, rad: Float, al: Float) {
        NOW = android.os.SystemClock.uptimeMillis(); AL = al; REG = false
        val s = rad * 1.15f
        when (a.type) {
            IslandType.MUSIC -> {
                val bm = a.art
                if (bm != null) roundBmp(c, bm, cx - rad * 0.68f, cy - rad * 0.68f, cx + rad * 0.68f, cy + rad * 0.68f, rad * 0.68f, al)
                else wave(c, cx - (3 * dp(2.6f) + 2 * dp(1.8f)) / 2f, cy, 3, dp(2.6f), dp(1.8f), rad, { accent(a) }, al, if (a.playing) 1f else 0.15f)
            }
            IslandType.CALL_IN, IslandType.CALL -> handset(c, cx, cy, s, GREEN, al, -135f)
            IslandType.TIMER -> {
                val frac = if (a.totalMs > 0) (a.counter().toFloat() / a.totalMs).coerceIn(0f, 1f) else 0f
                ring(c, cx, cy, rad * 0.5f, dp(2.4f), frac, ORANGE, al)
            }
            IslandType.STOPWATCH -> stopwatch(c, cx, cy, s, ORANGE, al, a.counter() / 1000f)
            IslandType.NAV -> navIcon(c, a, cx, cy, rad * 1.2f, al)
            IslandType.REC_SCREEN -> { setC(p, RED, al * (0.55f + 0.45f * sin(NOW / 1000f * 5f))); c.drawCircle(cx, cy, rad * 0.3f, p) }
            IslandType.REC_VOICE -> mic(c, cx, cy, s, RED, al)
            IslandType.DOWNLOAD -> { ring(c, cx, cy, rad * 0.52f, dp(2.2f), a.progress.coerceAtLeast(0f), BLUE, al); arrowDown(c, cx, cy, rad * 0.62f, BLUE, al) }
            IslandType.SILENT -> bell(c, cx, cy, s, ringerColor(a), al, 0f, if (a.ringer == 2) 0f else 1f)
            IslandType.CHARGE -> bolt(c, cx, cy, s, GREEN, al)
            IslandType.AIRPODS -> if (a.sub == "hp") headphones(c, cx, cy, s, WHITE, al) else earbuds(c, cx, cy, s, WHITE, al)
            IslandType.MESSAGE -> avatar(c, cx, cy, rad * 0.72f, a, al)
        }
    }

    // ------------------------------------------------------------------ EXPANDED

    fun expanded(c: Canvas, a: Act, l: Float, t: Float, r: Float, b: Float, al: Float, now: Long, regs: Boolean) {
        NOW = now; AL = al; REG = regs
        L = l; R = r; B = b
        T = t + max(0f, eng.islandH() - dp(37f))
        when (a.type) {
            IslandType.MUSIC -> exMusic(c, a)
            IslandType.CALL_IN, IslandType.CALL -> exCall(c, a)
            IslandType.TIMER, IslandType.STOPWATCH -> exTimer(c, a)
            IslandType.NAV -> exNav(c, a)
            IslandType.REC_SCREEN -> exRecScreen(c, a)
            IslandType.REC_VOICE -> exRecVoice(c, a)
            IslandType.DOWNLOAD -> exDownload(c, a)
            IslandType.MESSAGE -> exMessage(c, a)
            IslandType.AIRPODS -> exAirpods(c, a)
            else -> Unit
        }
    }

    private fun circBtn(c: Canvas, cx: Float, cy: Float, rad: Float, bg: Int, bgA: Float) {
        setC(p, bg, bgA * AL); c.drawCircle(cx, cy, rad, p)
    }

    private fun exMusic(c: Canvas, a: Act) {
        val pad = dp(18f)
        val s = dp(58f)
        artTile(c, a, L + pad, T + dp(16f), s, dp(13f), AL)
        val tx = L + pad + s + dp(12f)
        val mw = R - pad - dp(34f) - tx
        txt(c, a.title.ifEmpty { "Tidak ada judul" }, tx, T + dp(50f), dp(17f), WHITE, AL, Paint.Align.LEFT, mw)
        txt(c, a.text, tx, T + dp(72f), dp(15f), GRAY, AL, Paint.Align.LEFT, mw)
        wave(c, R - pad - (4 * dp(3f) + 3 * dp(2.4f)), T + dp(24f), 4, dp(3f), dp(2.4f), dp(22f), { accent(a) }, AL, if (a.playing) 1f else 0.14f)

        val by = T + dp(106f)
        val bl = L + pad
        val br = R - pad
        val frac = if (a.durMs > 0) a.position().toFloat() / a.durMs else 0f
        rf.set(bl, by - dp(2.3f), br, by + dp(2.3f)); setC(p, WHITE, 0.26f * AL); c.drawRoundRect(rf, dp(2.3f), dp(2.3f), p)
        rf.set(bl, by - dp(2.3f), bl + (br - bl) * frac.coerceIn(0f, 1f), by + dp(2.3f)); setC(p, WHITE, AL); c.drawRoundRect(rf, dp(2.3f), dp(2.3f), p)
        reg("seek", bl, by - dp(14f), br, by + dp(14f))
        txt(c, fmt(a.position()), bl, T + dp(121f), dp(12f), GRAY, AL)
        val rem = if (a.durMs > 0) "-" + fmt(max(0L, a.durMs - a.position())) else ""
        txt(c, rem, br, T + dp(121f), dp(12f), GRAY, AL, Paint.Align.RIGHT)

        val cyc = T + dp(149f)
        val cx = (L + R) / 2f
        skipGlyph(c, cx - dp(78f), cyc, dp(30f), WHITE, AL, false)
        if (a.playing) pauseGlyph(c, cx, cyc, dp(32f), WHITE, AL) else playGlyph(c, cx, cyc, dp(32f), WHITE, AL)
        skipGlyph(c, cx + dp(78f), cyc, dp(30f), WHITE, AL, true)
        reg("prev", cx - dp(78f) - dp(30f), cyc - dp(26f), cx - dp(78f) + dp(30f), cyc + dp(26f))
        reg("play", cx - dp(30f), cyc - dp(26f), cx + dp(30f), cyc + dp(26f))
        reg("next", cx + dp(78f) - dp(30f), cyc - dp(26f), cx + dp(78f) + dp(30f), cyc + dp(26f))
    }

    private fun exCall(c: Canvas, a: Act) {
        val pad = dp(18f)
        val cyc = T + dp(58f)
        val rr = dp(26f)
        avatar(c, L + pad + rr, cyc, rr, a, AL)
        val tx = L + pad + rr * 2 + dp(12f)
        val bw = if (a.type == IslandType.CALL_IN) dp(50f) * 2 + dp(14f) else dp(50f)
        val mw = R - pad - bw - dp(10f) - tx
        val tm = NOW / 1000f
        if (a.type == IslandType.CALL_IN) txt(c, a.sub.ifEmpty { "Panggilan masuk" }, tx, T + dp(46f), dp(13f), GRAY, AL, Paint.Align.LEFT, mw)
        else txt(c, fmt(a.counter()), tx, T + dp(46f), dp(15f), GREEN, AL)
        txt(c, a.title.ifEmpty { "Tidak dikenal" }, tx, T + dp(70f), dp(19f), WHITE, AL, Paint.Align.LEFT, mw)
        val bx = R - pad - dp(25f)
        circBtn(c, bx, cyc, dp(25f), RED, 1f)
        handset(c, bx, cyc, dp(24f), WHITE, AL, 0f)
        reg(if (a.type == IslandType.CALL_IN) "decline" else "end", bx - dp(25f), cyc - dp(25f), bx + dp(25f), cyc + dp(25f))
        if (a.type == IslandType.CALL_IN) {
            val ax = bx - dp(50f) - dp(14f)
            val pulse = 1f + 0.04f * sin(tm * 6f)
            c.save(); c.scale(pulse, pulse, ax, cyc)
            circBtn(c, ax, cyc, dp(25f), GREEN, 1f)
            handset(c, ax, cyc, dp(24f), WHITE, AL, -135f)
            c.restore()
            reg("accept", ax - dp(25f), cyc - dp(25f), ax + dp(25f), cyc + dp(25f))
        }
    }

    private fun exTimer(c: Canvas, a: Act) {
        val pad = dp(18f)
        val cyc = T + dp(58f)
        val rr = dp(25f)
        val isSw = a.type == IslandType.STOPWATCH
        val col = ORANGE
        val b1 = L + pad + rr
        circBtn(c, b1, cyc, rr, col, 0.26f)
        if (a.pausedMs >= 0) playGlyph(c, b1, cyc, dp(20f), col, AL) else pauseGlyph(c, b1, cyc, dp(20f), col, AL)
        reg("pause", b1 - rr, cyc - rr, b1 + rr, cyc + rr)
        val b2 = b1 + rr * 2 + dp(12f)
        circBtn(c, b2, cyc, rr, Color.parseColor("#3A3A3C"), 1f)
        xGlyph(c, b2, cyc, dp(20f), WHITE, AL)
        reg(if (isSw && a.actions.containsKey("lap")) "lap" else "stop", b2 - rr, cyc - rr, b2 + rr, cyc + rr)
        val tw = txt(c, fmt(a.counter()), R - pad, cyc + dp(1f), dp(38f), col, AL, Paint.Align.RIGHT)
        txt(c, if (isSw) "Stopwatch" else "Timer", R - pad - tw - dp(10f), cyc + dp(8f), dp(15f), col, AL, Paint.Align.RIGHT)
    }

    private fun exNav(c: Canvas, a: Act) {
        val pad = dp(18f)
        val s = dp(46f)
        navIcon(c, a, L + pad + s / 2f, T + dp(64f), s, AL)
        val tx = L + pad + s + dp(14f)
        val mw = R - pad - tx
        if (a.sub.isNotEmpty()) txt(c, a.sub, tx, T + dp(50f), dp(15f), GRAY, AL, Paint.Align.LEFT, mw)
        txt(c, a.title, tx, T + dp(74f), dp(20f), WHITE, AL, Paint.Align.LEFT, mw)
        if (a.text.isNotEmpty()) txt(c, a.text, tx, T + dp(98f), dp(14f), GRAY, AL, Paint.Align.LEFT, mw)
    }

    private fun exRecScreen(c: Canvas, a: Act) {
        val pad = dp(18f)
        val tm = NOW / 1000f
        val pulse = 0.55f + 0.45f * sin(tm * 5f)
        setC(p, RED, AL * pulse); c.drawCircle(L + pad + dp(6f), T + dp(48f), dp(6f), p)
        txt(c, fmt(a.counter(), true), L + pad + dp(20f), T + dp(48f), dp(24f), RED, AL)
        txt(c, a.title.ifEmpty { "Perekaman layar" }, L + pad, T + dp(76f), dp(20f), WHITE, AL, Paint.Align.LEFT, R - L - pad * 2 - dp(80f))
        val cx = R - pad - dp(27f)
        val cy = T + dp(60f)
        sp.strokeWidth = dp(3f); setC(sp, WHITE, AL); c.drawCircle(cx, cy, dp(25f), sp)
        val q = dp(9f) * (1f - 0.06f * sin(tm * 5f))
        rf.set(cx - q, cy - q, cx + q, cy + q); setC(p, RED, AL); c.drawRoundRect(rf, dp(4f), dp(4f), p)
        reg("stop", cx - dp(28f), cy - dp(28f), cx + dp(28f), cy + dp(28f))
    }

    private fun exRecVoice(c: Canvas, a: Act) {
        val pad = dp(18f)
        val cyc = T + dp(58f)
        circBtn(c, L + pad + dp(24f), cyc, dp(24f), RED, 1f)
        mic(c, L + pad + dp(24f), cyc, dp(24f), WHITE, AL)
        val tx = L + pad + dp(48f) + dp(14f)
        txt(c, a.title.ifEmpty { "Perekaman suara" }, tx, T + dp(50f), dp(17f), WHITE, AL, Paint.Align.LEFT, R - pad - dp(110f) - tx)
        txt(c, fmt(a.counter(), true), tx, T + dp(74f), dp(15f), RED, AL)
        val n = 14
        val bw = dp(3f)
        val gp = dp(3f)
        wave(c, R - pad - (n * bw + (n - 1) * gp), cyc, n, bw, gp, dp(38f), { i -> lerpC(RED, PINK, i / 13f) }, AL, 0.95f)
    }

    private fun exDownload(c: Canvas, a: Act) {
        val pad = dp(18f)
        val cyc = T + dp(56f)
        val rr = dp(22f)
        circBtn(c, L + pad + rr, cyc, rr, if (a.done) GREEN else BLUE, 0.22f)
        if (a.done) check(c, L + pad + rr, cyc, dp(22f), GREEN, AL) else arrowDown(c, L + pad + rr, cyc, dp(21f), BLUE, AL)
        val tx = L + pad + rr * 2 + dp(12f)
        val pct = (a.progress.coerceAtLeast(0f) * 100).toInt()
        val right = if (a.done) "" else "$pct%"
        val rw = if (right.isEmpty()) 0f else txt(c, right, R - pad, T + dp(50f), dp(20f), WHITE, AL, Paint.Align.RIGHT)
        txt(c, a.title.ifEmpty { "Unduhan" }, tx, T + dp(48f), dp(17f), WHITE, AL, Paint.Align.LEFT, R - pad - rw - dp(10f) - tx)
        val sub = if (a.done) "Unduhan selesai" else if (a.text.isNotEmpty()) a.text else "Mengunduh"
        txt(c, sub, tx, T + dp(71f), dp(14f), GRAY, AL, Paint.Align.LEFT, R - pad - tx)
        val by = T + dp(95f)
        rf.set(L + pad, by - dp(2.5f), R - pad, by + dp(2.5f)); setC(p, WHITE, 0.2f * AL); c.drawRoundRect(rf, dp(2.5f), dp(2.5f), p)
        rf.set(L + pad, by - dp(2.5f), L + pad + (R - L - pad * 2) * a.progress.coerceIn(0f, 1f), by + dp(2.5f))
        setC(p, if (a.done) GREEN else BLUE, AL); c.drawRoundRect(rf, dp(2.5f), dp(2.5f), p)
    }

    private fun fillBmp(c: Canvas, bm: Bitmap, l: Float, t: Float, r: Float, b: Float, rad: Float, a: Float) {
        val dw = r - l
        val dh = b - t
        val sa = bm.width.toFloat() / bm.height
        val da = dw / dh
        if (sa > da) { val sw = (bm.height * da).toInt(); src.set((bm.width - sw) / 2, 0, (bm.width + sw) / 2, bm.height) }
        else { val sh = (bm.width / da).toInt(); src.set(0, (bm.height - sh) / 2, bm.width, (bm.height + sh) / 2) }
        rf.set(l, t, r, b)
        clp.rewind(); clp.addRoundRect(rf, rad, rad, Path.Direction.CW)
        c.save(); c.clipPath(clp)
        pic.alpha = (255 * a.coerceIn(0f, 1f)).toInt(); pic.colorFilter = null
        c.drawBitmap(bm, src, rf, pic)
        c.restore()
    }

    private fun exBanner(c: Canvas, a: Act) {
        val pad = dp(18f)
        val rr = dp(22f)
        val cyc = T + dp(58f)
        avatar(c, L + pad + rr, cyc, rr, a, AL)
        appBadge(c, a, L + pad + rr + rr * 0.72f, cyc + rr * 0.72f, dp(17f), AL)
        val tx = L + pad + rr * 2 + dp(12f)
        txt(c, a.title, tx, T + dp(48f), dp(17f), WHITE, AL, Paint.Align.LEFT, R - pad - tx)
        var y = T + dp(72f)
        for (ln in bannerLines(a, R - L)) {
            txt(c, ln, tx, y, dp(15f), Color.parseColor("#E5E5EA"), AL, Paint.Align.LEFT, R - pad - tx)
            y += dp(21f)
        }
    }

    private fun exMessage(c: Canvas, a: Act) {
        if (a.stage == 0) { exBanner(c, a); return }
        val pad = dp(18f)
        val cyc = T + dp(58f)
        val rr = dp(22f)
        avatar(c, L + pad + rr, cyc, rr, a, AL)
        appBadge(c, a, L + pad + rr + rr * 0.72f, cyc + rr * 0.72f, dp(17f), AL)
        val tx = L + pad + rr * 2 + dp(12f)
        val bx = R - pad - dp(17f)
        txt(c, a.title, tx, T + dp(51f), dp(16f), WHITE, AL, Paint.Align.LEFT, bx - dp(24f) - tx)
        if (a.sub.isNotEmpty()) txt(c, a.sub, tx, T + dp(72f), dp(13f), GRAY, AL, Paint.Align.LEFT, bx - dp(24f) - tx)
        // tombol perbesar / ringkas
        circBtn(c, bx, cyc, dp(17f), Color.parseColor("#3A3A3C"), 1f)
        glyph(c, bx, cyc, dp(15f) / 1.7f) {
            setC(sp, WHITE, AL); sp.strokeWidth = 0.14f
            if (a.full) { c.drawLine(0.75f, -0.75f, 0.1f, -0.1f, sp); c.drawLine(-0.75f, 0.75f, -0.1f, 0.1f, sp) }
            else { c.drawLine(0.1f, -0.1f, 0.75f, -0.75f, sp); c.drawLine(-0.1f, 0.1f, -0.75f, 0.75f, sp) }
            path.rewind(); path.moveTo(0.3f, -0.8f); path.lineTo(0.8f, -0.8f); path.lineTo(0.8f, -0.3f)
            if (!a.full) c.drawPath(path, sp)
            path.rewind(); path.moveTo(-0.3f, 0.8f); path.lineTo(-0.8f, 0.8f); path.lineTo(-0.8f, 0.3f)
            if (!a.full) c.drawPath(path, sp)
        }
        reg("full", bx - dp(24f), cyc - dp(24f), bx + dp(24f), cyc + dp(24f))

        val maxW = R - L - pad * 2
        val body = msgBody(a, maxW)
        val lh = dp(21f)
        var y = T + dp(96f) + dp(8f)
        body.forEach { (s, latest) ->
            txt(c, s, L + pad, y + lh / 2f, dp(16f), if (latest) WHITE else GRAY, AL)
            y += lh
        }
        if (body.isEmpty()) y += lh
        val bm = a.pic
        if (bm != null) {
            y += dp(10f)
            val ph = picHeight(a, maxW)
            fillBmp(c, bm, L + pad, y, R - pad, y + ph, dp(18f), AL)
            y += ph
        }
        if (a.canReply) {
            val top = B - dp(16f) - dp(46f)
            rf.set(L + pad, top, R - pad, top + dp(46f))
            setC(p, Color.parseColor("#2C2C2E"), AL); c.drawRoundRect(rf, dp(23f), dp(23f), p)
            val first = a.title.trim().split(' ').firstOrNull().orEmpty()
            txt(c, "Balas $first…", L + pad + dp(18f), top + dp(23f), dp(15f), GRAY, AL, Paint.Align.LEFT, maxW - dp(70f))
            val sx = R - pad - dp(23f)
            circBtn(c, sx, top + dp(23f), dp(17f), BLUE, 1f)
            glyph(c, sx, top + dp(23f), dp(14f) / 1.7f) {
                setC(sp, WHITE, AL); sp.strokeWidth = 0.2f
                c.drawLine(0f, 0.7f, 0f, -0.6f, sp)
                path.rewind(); path.moveTo(-0.5f, -0.1f); path.lineTo(0f, -0.65f); path.lineTo(0.5f, -0.1f)
                c.drawPath(path, sp)
            }
            reg("reply", L + pad, top, R - pad, top + dp(46f))
        }
    }

    private fun easeBack(x: Float): Float {
        val k = sm(x) - 1f
        return 1f + 2.4f * k * k * k + 1.4f * k * k
    }

    private fun exAirpods(c: Canvas, a: Act) {
        val pad = dp(18f)
        val cyc = T + dp(58f)
        val age = (NOW - a.startedAt) / 450f
        val sc = 0.55f + 0.45f * easeBack(age)
        val gx = L + pad + dp(26f)
        c.save(); c.scale(sc, sc, gx, cyc)
        if (a.sub == "hp") headphones(c, gx, cyc, dp(46f), WHITE, AL) else earbuds(c, gx, cyc, dp(46f), WHITE, AL)
        c.restore()
        val tx = L + pad + dp(52f) + dp(14f)
        txt(c, a.title.ifEmpty { "Headset" }, tx, T + dp(50f), dp(17f), WHITE, AL, Paint.Align.LEFT, R - pad - dp(60f) - tx)
        txt(c, "Terhubung", tx, T + dp(74f), dp(14f), GRAY, AL)
        val rx = R - pad - dp(22f)
        if (a.battery >= 0) {
            ring(c, rx, cyc, dp(19f), dp(3.6f), a.battery / 100f * sm(age), GREEN, AL)
            txt(c, "${a.battery}", rx, cyc, dp(12f), WHITE, AL, Paint.Align.CENTER)
        } else {
            circBtn(c, rx, cyc, dp(19f), GREEN, 0.25f)
            check(c, rx, cyc, dp(18f), GREEN, AL)
        }
    }
}
