package com.fengios.systemui27

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View

/** Satu View untuk seluruh status bar: ringan, tanpa layout bertingkat. */
class StatusBarView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    var statusH = dp(48f)
    var timeText = "9:41"
    var signal = 4
    var netType = ""
    var wifi = 0 // 0 = tidak tersambung, 1..3 = level
    var battery = 100
    var charging = false
    var powerSave = false
    var percentInside = true
    var iconColor = Color.WHITE
    var bgColor = Color.TRANSPARENT
    var island = true
    var islandW = 126f
    var islandH = 37f
    var islandTop = 11f
    var landscape = false
    var islandText = ""
    var expand = 0f
        set(v) {
            field = v
            invalidate()
        }

    private val green = Color.parseColor("#34C759")
    private val yellow = Color.parseColor("#FFCC00")
    private val red = Color.parseColor("#FF3B30")

    private fun semibold(): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 600, false)
        else Typeface.create("sans-serif-medium", Typeface.BOLD)

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = semibold()
    }
    private val np = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = semibold()
    }
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private val clip = Path()

    private fun vd(id: Int): Drawable = resources.getDrawable(id, context.theme).mutate()
    private val sig = intArrayOf(
        R.drawable.ic_sig_1, R.drawable.ic_sig_2, R.drawable.ic_sig_3, R.drawable.ic_sig_4
    ).map { vd(it) }
    private val wf = intArrayOf(
        R.drawable.ic_wifi_1, R.drawable.ic_wifi_2, R.drawable.ic_wifi_3
    ).map { vd(it) }
    private val bat = vd(R.drawable.ic_battery)
    private val bolt = vd(R.drawable.ic_bolt)

    private fun lum(c: Int) =
        (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    private fun ic(c: Canvas, dr: Drawable, x: Float, y: Float, w: Float, h: Float, color: Int, a: Int = 255) {
        dr.setBounds(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h))
        dr.setTint(color)
        dr.alpha = a
        dr.draw(c)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        if (Color.alpha(bgColor) > 0) {
            p.color = bgColor
            c.drawRect(0f, 0f, w, statusH, p)
        }
        val showIsland = island && !landscape
        val iTop = dp(islandTop)
        val iH = dp(islandH)
        val iW = dp(islandW)
        val cy = if (showIsland) iTop + iH / 2 else statusH / 2
        val iL = (w - iW) / 2
        val iR = iL + iW
        val leftEnd = if (showIsland) iL else w * 0.38f
        val rightStart = if (showIsland) iR else w * 0.62f

        if (showIsland) drawIsland(c, w, iTop, iH, iW)

        // ---- jam ----
        tp.color = iconColor
        tp.textSize = dp(16.5f)
        val tfm = tp.fontMetrics
        val ty = cy - (tfm.ascent + tfm.descent) / 2
        val tw = tp.measureText(timeText)
        val tx = if (landscape) dp(28f) + tw / 2 else leftEnd / 2
        c.drawText(timeText, tx, ty, tp)

        // ---- klaster kanan ----
        val gap = dp(6f)
        val sigW = dp(17f); val sigH = dp(11f)
        val wifiW = dp(17f); val wifiH = dp(12f)
        val batW = dp(27f); val batH = dp(13f)
        np.color = iconColor
        np.textSize = dp(12.5f)
        val nfm = np.fontMetrics
        val ny = cy - (nfm.ascent + nfm.descent) / 2
        val netW = if (wifi > 0) wifiW else if (netType.isNotEmpty()) np.measureText(netType) else 0f
        val pctOut = if (!percentInside) "$battery%" else ""
        val pctW = if (pctOut.isNotEmpty()) np.measureText(pctOut) + dp(4f) else 0f
        val boltOutW = if (charging && !percentInside) dp(6f) + dp(3f) else 0f
        val total = sigW + gap + (if (netW > 0) netW + gap else 0f) + pctW + boltOutW + batW
        val cx = if (landscape) w - dp(28f) - total / 2 else (rightStart + w) / 2
        var x = cx - total / 2

        for (i in 0..3) ic(c, sig[i], x, cy - sigH / 2, sigW, sigH, iconColor, if (i < signal) 255 else 90)
        x += sigW + gap

        if (wifi > 0) {
            for (i in 0..2) ic(c, wf[i], x, cy - wifiH / 2, wifiW, wifiH, iconColor, if (i < wifi) 255 else 90)
            x += wifiW + gap
        } else if (netType.isNotEmpty()) {
            c.drawText(netType, x, ny, np)
            x += netW + gap
        }

        if (pctOut.isNotEmpty()) {
            c.drawText(pctOut, x, ny, np)
            x += pctW
        }
        if (boltOutW > 0f) {
            ic(c, bolt, x, cy - dp(4f), dp(5f), dp(8f), green)
            x += boltOutW
        }

        // ---- baterai ----
        val by = cy - batH / 2
        ic(c, bat, x, by, batW, batH, iconColor)
        val pct = battery.coerceIn(0, 100)
        val fillColor = when {
            charging -> green
            powerSave -> yellow
            pct <= 20 -> red
            else -> iconColor
        }
        val inL = x + dp(1.9f); val inR = x + dp(22.1f)
        val inT = by + dp(1.9f); val inB = by + dp(11.1f)
        val fr = inL + (inR - inL) * pct / 100f
        if (pct > 0) {
            clip.reset()
            clip.addRoundRect(RectF(inL, inT, inR, inB), dp(2.3f), dp(2.3f), Path.Direction.CW)
            c.save()
            c.clipPath(clip)
            p.color = fillColor
            c.drawRect(inL, inT, fr, inB, p)
            c.restore()
        }
        if (percentInside) {
            val s = pct.toString()
            bp.textSize = dp(10f)
            val bfm = bp.fontMetrics
            val by2 = cy - (bfm.ascent + bfm.descent) / 2
            val showBolt = charging && pct < 100
            val boltW = dp(4.8f); val bg = dp(1f)
            val bw = bp.measureText(s)
            val contentW = bw + if (showBolt) boltW + bg else 0f
            val sx = (inL + inR) / 2 - contentW / 2
            val inverse = if (lum(fillColor) > 0.5f) Color.BLACK else Color.WHITE
            fun content(col: Int) {
                bp.color = col
                var tx2 = sx
                if (showBolt) {
                    ic(c, bolt, sx, cy - dp(3.6f), boltW, dp(7.2f), col)
                    tx2 += boltW + bg
                }
                c.drawText(s, tx2, by2, bp)
            }
            c.save(); c.clipRect(x, by, fr, by + batH); content(inverse); c.restore()
            c.save(); c.clipRect(fr, by, x + batW, by + batH); content(iconColor); c.restore()
        }
    }

    private fun drawIsland(c: Canvas, w: Float, iTop: Float, iH: Float, iW: Float) {
        val e = expand
        val maxW = minOf(w * 0.62f, dp(230f))
        val cw = iW + (maxW - iW) * e
        val ch = iH + dp(6f) * e
        val l = (w - cw) / 2
        val t = iTop - dp(1f) * e
        p.color = Color.BLACK
        c.drawRoundRect(l, t, l + cw, t + ch, ch / 2, ch / 2, p)
        val a = ((e - 0.55f) / 0.45f).coerceIn(0f, 1f)
        if (a > 0f) {
            val al = (255 * a).toInt()
            tp.textSize = dp(13f)
            tp.color = Color.argb(al, 255, 255, 255)
            val tfm = tp.fontMetrics
            val tw = tp.measureText(islandText)
            val bw = dp(5f) + dp(6f)
            val start = (w - (tw + bw)) / 2
            val cy = t + ch / 2
            ic(c, bolt, start, cy - dp(4f), dp(5f), dp(8f), green, al)
            c.drawText(islandText, start + bw + tw / 2, cy - (tfm.ascent + tfm.descent) / 2, tp)
        }
    }
}
