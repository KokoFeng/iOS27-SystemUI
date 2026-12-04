package com.fengios.systemui27

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import kotlin.math.min

/**
 * Pratinjau ala iPhone: bezel titanium, layar dengan wallpaper gelombang kaca, tampilan terkunci (atas)
 * atau dock + home indicator (bawah). Komponennya asli (StatusBarView / HomeBarView) lalu diskalakan.
 */
class PhonePreview(ctx: Context, private val pal: Pal, private val isBottom: Boolean, cfg: Cfg) : FrameLayout(ctx) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    val status: StatusBarView?
    val home: HomeBarView?

    private val phone = Phone(ctx)
    private val DW = 410f
    private val DH = if (isBottom) 300f else 330f
    private var k = 1f

    init {
        addView(phone, LayoutParams(dp(DW).toInt(), dp(DH).toInt()))
        if (!isBottom) {
            status = StatusBarView(ctx).apply {
                statusH = dp(62f)
                isl.local = true
                setOnTouchListener { _, ev -> isl.touch(ev) }
            }
            phone.addView(status, LayoutParams(dp(390f).toInt(), dp(200f).toInt()).apply { leftMargin = dp(10f).toInt(); topMargin = dp(10f).toInt() })
            home = null
        } else {
            status = null
            home = HomeBarView(ctx).apply {
                thick = cfg.lineThick.toFloat(); lineW = cfg.lineW.toFloat(); lineColor = Color.WHITE
                canAct = { false }
            }
            phone.addView(home, LayoutParams(dp(cfg.lineW + 44f).toInt(), dp(36f).toInt()).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10f).toInt()
            })
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        val aw = MeasureSpec.getSize(w)
        k = min(1f, aw / dp(DW))
        phone.measure(MeasureSpec.makeMeasureSpec(dp(DW).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(dp(DH).toInt(), MeasureSpec.EXACTLY))
        setMeasuredDimension(aw, (dp(DH) * k).toInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        phone.layout(0, 0, dp(DW).toInt(), dp(DH).toInt())
        phone.pivotX = 0f; phone.pivotY = 0f
        phone.scaleX = k; phone.scaleY = k
        phone.translationX = (width - dp(DW) * k) / 2f
    }

    private inner class Phone(ctx: Context) : FrameLayout(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val font: Typeface = try { resources.getFont(R.font.inter_semibold) } catch (_: Throwable) { Typeface.DEFAULT_BOLD }

        init { setWillNotDraw(false) }

        override fun onDraw(c: Canvas) {
            val w = dp(DW)
            val h = dp(DH)
            val ext = dp(140f)
            val top = if (isBottom) -ext else 0f
            val bot = if (isBottom) h else h + ext
            // bezel
            p.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(Color.parseColor("#2A2A2E"), Color.parseColor("#0D0D0F"), Color.parseColor("#2A2A2E")), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(0f, top, w, bot), dp(66f), dp(66f), p)
            p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.4f); p.color = Color.parseColor("#55FFFFFF")
            c.drawRoundRect(RectF(dp(0.7f), top + dp(0.7f), w - dp(0.7f), bot - dp(0.7f)), dp(65.3f), dp(65.3f), p)
            p.style = Paint.Style.FILL

            // layar
            val sl = dp(10f); val sr = w - dp(10f)
            val st = if (isBottom) top + dp(10f) else dp(10f)
            val sb = if (isBottom) h - dp(10f) else bot - dp(10f)
            val scr = RectF(sl, st, sr, sb)
            path.reset(); path.addRoundRect(scr, dp(56f), dp(56f), Path.Direction.CW)
            c.save(); c.clipPath(path)
            wallpaper(c, scr)
            if (isBottom) dock(c, scr, sb) else lock(c, sl, sr)
            c.restore()
            // pinggiran kaca layar
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = Color.parseColor("#22FFFFFF")
            c.drawRoundRect(scr, dp(56f), dp(56f), p)
            p.style = Paint.Style.FILL
        }

        private fun wallpaper(c: Canvas, r: RectF) {
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
                intArrayOf(Color.parseColor("#06173F"), Color.parseColor("#0B318A"), Color.parseColor("#1A5BC8")), null, Shader.TileMode.CLAMP)
            c.drawRect(r, p); p.shader = null
            val w = r.width()
            // cakram biru kanan atas
            val bx = r.right - w * 0.05f; val by = r.top + w * 0.25f; val br = w * 0.62f
            p.shader = RadialGradient(bx, by, br, intArrayOf(Color.parseColor("#6D94F5"), Color.parseColor("#3358C9"), Color.parseColor("#1B3E9E")), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(bx, by, br, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.6f); p.color = Color.parseColor("#6690C8FF")
            c.drawCircle(bx, by, br, p); p.style = Paint.Style.FILL
            // cakram hijau kebiruan kiri bawah
            val gx = r.left + w * 0.02f; val gy = r.bottom - w * 0.1f; val gr = w * 0.8f
            p.shader = RadialGradient(gx, gy, gr, intArrayOf(Color.parseColor("#59D8BB"), Color.parseColor("#1D8F86"), Color.parseColor("#0F5F78")), floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(gx, gy, gr, p); p.shader = null
            // kilau lembut atas
            p.shader = LinearGradient(0f, r.top, 0f, r.top + dp(140f), Color.parseColor("#22FFFFFF"), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRect(r.left, r.top, r.right, r.top + dp(140f), p); p.shader = null
        }

        private fun lock(c: Canvas, sl: Float, sr: Float) {
            val cx = (sl + sr) / 2
            p.typeface = font; p.textAlign = Paint.Align.CENTER
            p.color = Color.argb(215, 255, 255, 255); p.textSize = dp(21f)
            c.drawText("Selasa, 1 April", cx, dp(120f), p)
            p.color = Color.argb(190, 255, 255, 255); p.textSize = dp(112f)
            p.letterSpacing = -0.02f
            c.drawText("9:41", cx, dp(228f), p)
            p.letterSpacing = 0f
        }

        private fun dock(c: Canvas, scr: RectF, sb: Float) {
            val w = scr.width()
            // pencarian
            val sw = dp(92f); val sh = dp(28f)
            val sy = sb - dp(150f)
            p.color = Color.argb(70, 255, 255, 255)
            c.drawRoundRect((scr.centerX() - sw / 2), sy, (scr.centerX() + sw / 2), sy + sh, sh / 2, sh / 2, p)
            p.typeface = font; p.textAlign = Paint.Align.CENTER; p.color = Color.argb(230, 255, 255, 255); p.textSize = dp(13f)
            c.drawText("Search", scr.centerX(), sy + sh * 0.68f, p)
            // dock
            val dl = scr.left + dp(16f); val dr = scr.right - dp(16f)
            val dt = sb - dp(118f); val db = sb - dp(30f)
            p.color = Color.argb(64, 255, 255, 255)
            c.drawRoundRect(dl, dt, dr, db, dp(34f), dp(34f), p)
            val cols = intArrayOf(Color.parseColor("#34C759"), Color.parseColor("#F2F2F7"), Color.parseColor("#30D158"), Color.parseColor("#FF375F"))
            val isz = dp(62f); val gap = (dr - dl - isz * 4) / 5
            for (i in 0..3) {
                val x = dl + gap * (i + 1) + isz * i
                val y = dt + (db - dt - isz) / 2
                p.shader = LinearGradient(0f, y, 0f, y + isz, lighten(cols[i]), cols[i], Shader.TileMode.CLAMP)
                c.drawRoundRect(x, y, x + isz, y + isz, isz * 0.225f, isz * 0.225f, p)
                p.shader = null
            }
            p.textAlign = Paint.Align.LEFT
        }

        private fun lighten(col: Int): Int {
            val r = (Color.red(col) + (255 - Color.red(col)) * 0.22f).toInt()
            val g = (Color.green(col) + (255 - Color.green(col)) * 0.22f).toInt()
            val b = (Color.blue(col) + (255 - Color.blue(col)) * 0.22f).toInt()
            return Color.rgb(r, g, b)
        }

        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            // memudar ke latar halaman agar terlihat elegan (ponsel "terpotong")
            val w = dp(DW); val h = dp(DH)
            if (!isBottom) {
                p.shader = LinearGradient(0f, h - dp(110f), 0f, h, Color.TRANSPARENT, pal.bg, Shader.TileMode.CLAMP)
                c.drawRect(0f, h - dp(110f), w, h + 1f, p)
            } else {
                p.shader = LinearGradient(0f, 0f, 0f, dp(100f), pal.bg, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawRect(0f, -1f, w, dp(100f), p)
            }
            p.shader = null
        }
    }
}
