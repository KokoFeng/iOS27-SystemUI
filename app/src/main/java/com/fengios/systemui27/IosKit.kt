package com.fengios.systemui27

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView

class Pal(ctx: Context) {
    val dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val bg = if (dark) Color.BLACK else Color.parseColor("#F2F2F7")
    val cell = if (dark) Color.parseColor("#1C1C1E") else Color.WHITE
    val pressed = if (dark) Color.parseColor("#2C2C2E") else Color.parseColor("#D1D1D6")
    val label = if (dark) Color.WHITE else Color.BLACK
    val sec = if (dark) Color.parseColor("#98989F") else Color.parseColor("#8A8A8E")
    val sep = if (dark) Color.parseColor("#38383A") else Color.parseColor("#C6C6C8")
    val blue = if (dark) Color.parseColor("#0A84FF") else Color.parseColor("#007AFF")
    val green = Color.parseColor("#34C759")
    val track = if (dark) Color.parseColor("#39393D") else Color.parseColor("#E9E9EB")
}

private fun dpOf(v: View, x: Float) = x * v.resources.displayMetrics.density

/** Toggle gaya iOS (51x31) dengan animasi. */
class IosSwitch(ctx: Context, private val pal: Pal) : View(ctx) {
    var onChange: ((Boolean) -> Unit)? = null
    var checked = false
        private set
    private var t = 0f
    private var anim: ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ev = ArgbEvaluator()

    init {
        isClickable = true
        setOnClickListener { set(!checked, true); onChange?.invoke(checked) }
    }

    fun set(v: Boolean, animate: Boolean) {
        checked = v
        anim?.cancel()
        val to = if (v) 1f else 0f
        if (!animate) { t = to; invalidate(); return }
        anim = ValueAnimator.ofFloat(t, to).apply {
            duration = 260
            interpolator = Spring(0.8f, 20f)
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dpOf(this, 51f).toInt(), dpOf(this, 31f).toInt())

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.setShadowLayer(0f, 0f, 0f, 0)
        p.color = ev.evaluate(t.coerceIn(0f, 1f), pal.track, pal.green) as Int
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        val m = dpOf(this, 2f)
        val r = h / 2 - m
        val cx = m + r + (w - 2 * m - 2 * r) * t
        p.color = Color.WHITE
        p.setShadowLayer(dpOf(this, 2.5f), 0f, dpOf(this, 1f), Color.parseColor("#40000000"))
        c.drawCircle(cx, h / 2, r, p)
    }
}

/** Slider gaya iOS. */
class IosSlider(ctx: Context, private val pal: Pal, val min: Int, val max: Int) : View(ctx) {
    var value = min
        set(v) { field = v.coerceIn(min, max); invalidate() }
    var onChange: ((Int) -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), dpOf(this, 40f).toInt())

    override fun onDraw(c: Canvas) {
        val pad = dpOf(this, 14f)
        val cy = height / 2f
        val th = dpOf(this, 4f)
        val l = pad; val r = width - pad
        val x = l + (r - l) * (value - min) / (max - min).toFloat()
        p.setShadowLayer(0f, 0f, 0f, 0)
        p.color = pal.track
        c.drawRoundRect(l, cy - th / 2, r, cy + th / 2, th / 2, th / 2, p)
        p.color = pal.blue
        c.drawRoundRect(l, cy - th / 2, x, cy + th / 2, th / 2, th / 2, p)
        p.color = Color.WHITE
        p.setShadowLayer(dpOf(this, 3f), 0f, dpOf(this, 1f), Color.parseColor("#50000000"))
        c.drawCircle(x, cy, dpOf(this, 13f), p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val pad = dpOf(this, 14f)
                val f = ((e.x - pad) / (width - 2 * pad)).coerceIn(0f, 1f)
                val nv = min + Math.round(f * (max - min))
                if (nv != value) { value = nv; onChange?.invoke(nv) }
            }
        }
        return true
    }
}

/** Segmented control gaya iOS dengan pil yang meluncur. */
class IosSegmented(ctx: Context, private val pal: Pal, private val items: List<String>) : View(ctx) {
    var index = 0
        private set
    var onChange: ((Int) -> Unit)? = null
    private var pos = 0f
    private var anim: ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    fun set(i: Int, animate: Boolean) {
        index = i.coerceIn(0, items.size - 1)
        anim?.cancel()
        if (!animate) { pos = index.toFloat(); invalidate(); return }
        anim = ValueAnimator.ofFloat(pos, index.toFloat()).apply {
            duration = 300
            interpolator = Spring(0.8f, 18f)
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), dpOf(this, 32f).toInt())

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.setShadowLayer(0f, 0f, 0f, 0)
        p.color = if (pal.dark) Color.parseColor("#3D767680") else Color.parseColor("#1F767680")
        c.drawRoundRect(0f, 0f, w, h, dpOf(this, 9f), dpOf(this, 9f), p)
        val m = dpOf(this, 2f)
        val sw = (w - 2 * m) / items.size
        p.color = if (pal.dark) Color.parseColor("#636366") else Color.WHITE
        p.setShadowLayer(dpOf(this, 2f), 0f, dpOf(this, 1f), Color.parseColor("#26000000"))
        c.drawRoundRect(m + sw * pos, m, m + sw * pos + sw, h - m, dpOf(this, 7f), dpOf(this, 7f), p)
        tp.textSize = dpOf(this, 13f)
        val fm = tp.fontMetrics
        items.forEachIndexed { i, s ->
            tp.color = pal.label
            tp.typeface = if (i == index) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
            c.drawText(s, m + sw * i + sw / 2, h / 2 - (fm.ascent + fm.descent) / 2, tp)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val i = (e.x / (width / items.size.toFloat())).toInt().coerceIn(0, items.size - 1)
            if (i != index) { set(i, true); onChange?.invoke(i) }
        }
        return true
    }
}

class Chevron(ctx: Context, private val pal: Pal) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dpOf(this, 10f).toInt(), dpOf(this, 16f).toInt())
    override fun onDraw(c: Canvas) {
        p.color = if (pal.dark) Color.parseColor("#48484A") else Color.parseColor("#C4C4C7")
        p.strokeWidth = dpOf(this, 2.2f)
        val path = Path()
        path.moveTo(width * 0.2f, height * 0.12f); path.lineTo(width * 0.8f, height / 2f); path.lineTo(width * 0.2f, height * 0.88f)
        c.drawPath(path, p)
    }
}

/** Glyph putih sederhana di dalam tile berwarna (pengganti SF Symbols). */
class GlyphView(ctx: Context, private val kind: Int) : View(ctx) {
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val s = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        s.strokeWidth = w * 0.075f
        fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float, p: Paint) =
            c.drawRoundRect(RectF(l * w, t * h, r * w, b * h), rad * w, rad * w, p)
        when (kind) {
            0 -> { rr(0.28f, 0.14f, 0.72f, 0.86f, 0.1f, s); rr(0.40f, 0.22f, 0.60f, 0.28f, 0.03f, f); }
            1 -> rr(0.18f, 0.30f, 0.82f, 0.52f, 0.11f, f)
            2 -> { rr(0.28f, 0.14f, 0.72f, 0.86f, 0.1f, s); rr(0.40f, 0.72f, 0.60f, 0.77f, 0.03f, f) }
            3 -> {
                for (i in 0..2) {
                    val y = (0.30f + i * 0.20f) * h
                    c.drawLine(0.2f * w, y, 0.8f * w, y, s)
                    c.drawCircle((0.35f + 0.15f * ((i * 2) % 3)) * w, y, w * 0.07f, f)
                }
            }
            4 -> {
                val pth = Path()
                pth.moveTo(0.26f * w, 0.52f * h); pth.lineTo(0.43f * w, 0.69f * h); pth.lineTo(0.76f * w, 0.32f * h)
                s.strokeWidth = w * 0.1f
                c.drawPath(pth, s)
            }
            5 -> {
                val pth = Path()
                pth.moveTo(0.56f * w, 0.12f * h); pth.lineTo(0.30f * w, 0.55f * h); pth.lineTo(0.48f * w, 0.55f * h)
                pth.lineTo(0.42f * w, 0.88f * h); pth.lineTo(0.70f * w, 0.43f * h); pth.lineTo(0.52f * w, 0.43f * h); pth.close()
                c.drawPath(pth, f)
            }
            6 -> for (i in 0..3) rr(0.20f + i * 0.17f, 0.70f - i * 0.12f, 0.31f + i * 0.17f, 0.80f, 0.03f, f)
            8 -> { // pesawat
                val pth = Path()
                val pts = floatArrayOf(0.5f,0.12f, 0.57f,0.35f, 0.85f,0.55f, 0.85f,0.62f, 0.57f,0.52f, 0.55f,0.75f, 0.65f,0.82f,
                    0.65f,0.88f, 0.5f,0.84f, 0.35f,0.88f, 0.35f,0.82f, 0.45f,0.75f, 0.43f,0.52f, 0.15f,0.62f, 0.15f,0.55f, 0.43f,0.35f)
                pth.moveTo(pts[0] * w, pts[1] * h)
                var k = 2
                while (k < pts.size) { pth.lineTo(pts[k] * w, pts[k + 1] * h); k += 2 }
                pth.close()
                c.save(); c.rotate(-45f, w / 2, h / 2); c.drawPath(pth, f); c.restore()
            }
            9, 15 -> { // bel (15 = bel dicoret / senyap)
                val pth = Path()
                pth.moveTo(0.5f * w, 0.18f * h)
                pth.cubicTo(0.34f * w, 0.18f * h, 0.30f * w, 0.34f * h, 0.30f * w, 0.50f * h)
                pth.lineTo(0.30f * w, 0.62f * h); pth.lineTo(0.22f * w, 0.72f * h); pth.lineTo(0.78f * w, 0.72f * h)
                pth.lineTo(0.70f * w, 0.62f * h); pth.lineTo(0.70f * w, 0.50f * h)
                pth.cubicTo(0.70f * w, 0.34f * h, 0.66f * w, 0.18f * h, 0.5f * w, 0.18f * h)
                pth.close()
                c.drawPath(pth, f)
                c.drawCircle(0.5f * w, 0.80f * h, w * 0.06f, f)
                if (kind == 15) c.drawLine(0.22f * w, 0.20f * h, 0.78f * w, 0.84f * h, s)
            }
            10 -> { // bulan
                val a = Path(); a.addCircle(0.5f * w, 0.5f * h, w * 0.3f, Path.Direction.CW)
                val b = Path(); b.addCircle(0.62f * w, 0.4f * h, w * 0.26f, Path.Direction.CW)
                a.op(b, Path.Op.DIFFERENCE)
                c.drawPath(a, f)
            }
            11 -> { // bluetooth
                val pth = Path()
                pth.moveTo(0.34f * w, 0.34f * h); pth.lineTo(0.66f * w, 0.66f * h); pth.lineTo(0.5f * w, 0.82f * h)
                pth.lineTo(0.5f * w, 0.18f * h); pth.lineTo(0.66f * w, 0.34f * h); pth.lineTo(0.34f * w, 0.66f * h)
                c.drawPath(pth, s)
            }
            12 -> { // panah lokasi
                val pth = Path()
                pth.moveTo(0.74f * w, 0.26f * h); pth.lineTo(0.30f * w, 0.48f * h); pth.lineTo(0.52f * w, 0.52f * h)
                pth.lineTo(0.56f * w, 0.74f * h); pth.close()
                c.drawPath(pth, f)
            }
            13 -> { // VPN
                f.textSize = w * 0.27f; f.textAlign = Paint.Align.CENTER; f.typeface = Typeface.DEFAULT_BOLD
                c.drawText("VPN", 0.5f * w, 0.5f * h + w * 0.095f, f)
            }
            14 -> { // gesture: garis + panah naik
                rr(0.30f, 0.74f, 0.70f, 0.79f, 0.03f, f)
                val pth = Path()
                pth.moveTo(0.5f * w, 0.62f * h); pth.lineTo(0.5f * w, 0.24f * h)
                pth.moveTo(0.36f * w, 0.38f * h); pth.lineTo(0.5f * w, 0.24f * h); pth.lineTo(0.64f * w, 0.38f * h)
                c.drawPath(pth, s)
            }
            16 -> { // speaker + gelombang
                val pth = Path()
                pth.moveTo(0.20f * w, 0.40f * h); pth.lineTo(0.33f * w, 0.40f * h); pth.lineTo(0.47f * w, 0.27f * h)
                pth.lineTo(0.47f * w, 0.73f * h); pth.lineTo(0.33f * w, 0.60f * h); pth.lineTo(0.20f * w, 0.60f * h); pth.close()
                c.drawPath(pth, f)
                s.strokeWidth = w * 0.065f
                c.drawArc(RectF(0.47f * w - 0.13f * w, 0.5f * h - 0.13f * w, 0.47f * w + 0.13f * w, 0.5f * h + 0.13f * w), -45f, 90f, false, s)
                c.drawArc(RectF(0.47f * w - 0.24f * w, 0.5f * h - 0.24f * w, 0.47f * w + 0.24f * w, 0.5f * h + 0.24f * w), -45f, 90f, false, s)
            }
            17 -> { // tombol AssistiveTouch
                val sv = f.color
                f.color = Color.argb(120, 255, 255, 255)
                c.drawCircle(0.5f * w, 0.5f * h, w * 0.30f, f)
                f.color = Color.argb(200, 70, 70, 76)
                c.drawCircle(0.5f * w, 0.5f * h, w * 0.23f, f)
                f.color = Color.WHITE
                c.drawCircle(0.5f * w, 0.5f * h, w * 0.15f, f)
                f.color = sv
            }
            else -> for (i in 0..2) c.drawCircle((0.3f + i * 0.2f) * w, 0.5f * h, w * 0.06f, f)
        }
    }
}

/** Pembangun daftar grouped (Inset Grouped) ala Pengaturan iOS. */
class IosKit(val ctx: Context, val pal: Pal) {
    fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun sans(medium: Boolean) =
        if (medium) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT

    fun tv(text: String, sp: Float, color: Int, medium: Boolean = false): TextView =
        TextView(ctx).apply {
            this.text = Lang.tr(text); textSize = sp; setTextColor(color); typeface = sans(medium)
            includeFontPadding = false
        }

    fun header(parent: LinearLayout, text: String) {
        parent.addView(tv(Lang.tr(text).uppercase(), 13f, pal.sec).apply { setPadding(dp(32), dp(26), dp(16), dp(7)) })
    }

    fun footer(parent: LinearLayout, text: String): TextView {
        val t = tv(text, 13f, pal.sec).apply { setPadding(dp(32), dp(7), dp(24), 0); setLineSpacing(0f, 1.1f) }
        parent.addView(t)
        return t
    }

    fun group(parent: LinearLayout): LinearLayout {
        val g = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(pal.cell); cornerRadius = dp(22).toFloat() }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(22).toFloat())
            }
        }
        parent.addView(g, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), 0) })
        return g
    }

    private fun sepIfNeeded(g: LinearLayout, inset: Int) {
        if (g.childCount == 0) return
        g.addView(View(ctx).apply { setBackgroundColor(pal.sep) },
            LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(inset) })
    }

    fun tile(kind: Int, color: Int): View {
        val box = android.widget.FrameLayout(ctx).apply {
            background = GradientDrawable().apply { setColor(color); cornerRadius = dp(7).toFloat() }
        }
        box.addView(GlyphView(ctx, kind), android.widget.FrameLayout.LayoutParams(dp(29), dp(29)))
        return box.also { it.layoutParams = LinearLayout.LayoutParams(dp(29), dp(29)).apply { rightMargin = dp(14) } }
    }

    private fun pressable(v: View) {
        v.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(pal.pressed))
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    /** Baris dasar: [tile] judul ......... [kanan] */
    fun row(g: LinearLayout, kind: Int, color: Int, title: String, right: View?, onClick: (() -> Unit)? = null,
            titleColor: Int = pal.label): LinearLayout {
        sepIfNeeded(g, if (kind >= 0) 59 else 16)
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(46)
            setPadding(dp(16), dp(7), dp(16), dp(7))
        }
        if (kind >= 0) r.addView(tile(kind, color))
        r.addView(tv(title, 17f, titleColor), LinearLayout.LayoutParams(0, -2, 1f))
        if (right != null) r.addView(right)
        if (onClick != null) { pressable(r); r.setOnClickListener { onClick() } }
        g.addView(r, LinearLayout.LayoutParams(-1, -2))
        return r
    }

    fun valueChevron(value: String): LinearLayout {
        val l = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        l.addView(tv(value, 17f, pal.sec))
        l.addView(Chevron(ctx, pal), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        return l
    }

    fun switchRow(g: LinearLayout, kind: Int, color: Int, title: String, init: Boolean, onChange: (Boolean) -> Unit): IosSwitch {
        val sw = IosSwitch(ctx, pal).also { it.set(init, false); it.onChange = onChange }
        row(g, kind, color, title, sw)
        return sw
    }

    fun sliderRow(g: LinearLayout, title: String, min: Int, max: Int, init: Int, unit: String, onChange: (Int) -> Unit) {
        sepIfNeeded(g, 16)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(2)) }
        val top = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv(title, 17f, pal.label), LinearLayout.LayoutParams(0, -2, 1f))
        val vt = tv("$init$unit", 17f, pal.sec)
        top.addView(vt)
        col.addView(top)
        val sl = IosSlider(ctx, pal, min, max).apply {
            value = init
            this.onChange = { v -> vt.text = "$v$unit"; onChange(v) }
        }
        col.addView(sl, LinearLayout.LayoutParams(-1, -2).apply { setMargins(-dp(4), 0, -dp(4), 0) })
        g.addView(col, LinearLayout.LayoutParams(-1, -2))
    }

    fun segRow(g: LinearLayout, title: String, items: List<String>, init: Int, onChange: (Int) -> Unit) {
        sepIfNeeded(g, 16)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        col.addView(tv(title, 17f, pal.label))
        val sg = IosSegmented(ctx, pal, items).also { it.set(init, false); it.onChange = onChange }
        col.addView(sg, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        g.addView(col, LinearLayout.LayoutParams(-1, -2))
    }

    fun space(parent: ViewGroup, h: Int) {
        parent.addView(View(ctx), LinearLayout.LayoutParams(1, dp(h)))
    }
}
