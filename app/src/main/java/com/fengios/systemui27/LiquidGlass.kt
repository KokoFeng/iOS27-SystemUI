package com.fengios.systemui27

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

/**
 * Material Liquid Glass (modular, dipakai ulang untuk komponen FengOS lain). Badan kaca dibuat dari tangkapan layar di belakang pill:
 * tepi pill membelokkan cahaya (isi di luar tepi "terhimpit" ke dalam rim, seperti lensa),
 * isi tengah hampir bening, lalu diberi tint tipis, highlight rim, dan garis tepi dalam.
 */
object LiquidGlass {
    const val ZONE = 0.40f   // lebar zona lensa tepi (x lebar pill)
    const val AMP = 0.90f    // kekuatan pembiasan (x zona)

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** alfa tint putih; background gelap -> kaca terlihat abu terang, background terang -> lebih bening */
    fun tint(clear: Int, real: Boolean, lum: Float): Float {
        val k = clear.coerceIn(0, 100) / 100f
        val base = if (real) lerp(0.22f, 0.05f, k) else lerp(0.40f, 0.16f, k)
        return (base * (0.85f + 0.95f * (1f - lum))).coerceIn(0f, 0.6f)
    }
    private fun white(a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), 255, 255, 255)
    private fun black(a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), 0, 0, 0)

    fun lum(src: Bitmap): Float {
        var s = 0f
        var n = 0
        val sx = max(1, src.width / 6)
        val sy = max(1, src.height / 12)
        var y = sy / 2
        while (y < src.height) {
            var x = sx / 2
            while (x < src.width) {
                val p = src.getPixel(x, y)
                s += (0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)) / 255f
                n++
                x += sx
            }
            y += sy
        }
        return if (n == 0) 0.5f else s / n
    }

    /** kedalaman tujuan (dari tepi) untuk titik sumber berkedalaman sd */
    private fun destDepth(sd: Float, zone: Float, amp: Float, p: Float): Float {
        if (sd >= zone) return sd
        if (sd <= -amp) return sd + amp
        var lo = 0f
        var hi = zone
        repeat(18) {
            val mid = (lo + hi) / 2f
            val s = mid - amp * (1f - mid / zone).pow(p)
            if (s < sd) lo = mid else hi = mid
        }
        return (lo + hi) / 2f
    }

    private fun refract(c: Canvas, src: Bitmap, w: Int, m: Int, d: Float) {
        val cols = max(10, (src.width / (3f * d)).toInt())
        val rows = max(20, (src.height / (3f * d)).toInt())
        val verts = FloatArray((cols + 1) * (rows + 1) * 2)
        val h = src.height - 2 * m
        val r = w / 2f
        val zone = ZONE * w
        val amp = AMP * zone
        val cx = m + r
        val y0 = m + r
        val y1 = m + h - r
        var idx = 0
        for (j in 0..rows) {
            val ty = src.height * j / rows.toFloat()
            for (i in 0..cols) {
                val tx = src.width * i / cols.toFloat()
                val ay = ty.coerceIn(y0, y1)
                val qx = tx - cx
                val qy = ty - ay
                val len = hypot(qx, qy)
                var ox = tx
                var oy = ty
                if (len > 0.001f) {
                    val dd = destDepth(r - len, zone, amp, 2.0f)
                    val nl = r - dd
                    ox = cx + qx / len * nl
                    oy = ay + qy / len * nl
                }
                verts[idx++] = ox
                verts[idx++] = oy
            }
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val cm = ColorMatrix()
        cm.setSaturation(0.82f)
        paint.colorFilter = ColorMatrixColorFilter(cm)
        c.drawBitmapMesh(src, cols, rows, verts, 0, null, 0, paint)
    }

    /** ukuran hasil = (w + 2m) x (h + 2m); pill berada di (m, m) */
    fun build(backdrop: Bitmap?, w: Int, h: Int, m: Int, d: Float, clear: Int): Bitmap {
        val bw = w + 2 * m
        val bh = h + 2 * m
        val out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val r = w / 2f
        val box = RectF(m.toFloat(), m.toFloat(), (m + w).toFloat(), (m + h).toFloat())
        val cap = Path()
        cap.addRoundRect(box, r, r, Path.Direction.CW)
        var l = 0.5f
        val real = backdrop != null && backdrop.width == bw && backdrop.height == bh
        if (real && backdrop != null) {
            l = lum(backdrop)
            refract(c, backdrop, w, m, d)
            val inv = Path(cap)
            inv.fillType = Path.FillType.INVERSE_WINDING
            val clr = Paint(Paint.ANTI_ALIAS_FLAG)
            clr.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            c.drawPath(inv, clr)
        }

        // tint tipis (makin jernih = makin tipis)
        val a = tint(clear, real, l)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        tp.shader = LinearGradient(0f, box.top, 0f, box.bottom, white(a * 1.2f), white(a * 0.8f), Shader.TileMode.CLAMP)
        c.drawPath(cap, tp)

        // cahaya dalam lembut di tepi
        c.save()
        c.clipPath(cap)
        val gb = RectF(box)
        gb.inset(1.5f * d, 1.5f * d)
        val gp = Path()
        gp.addRoundRect(gb, r - 1.5f * d, r - 1.5f * d, Path.Direction.CW)
        val g = Paint(Paint.ANTI_ALIAS_FLAG)
        g.style = Paint.Style.STROKE
        g.strokeWidth = 4f * d
        g.color = white(0.20f)
        g.maskFilter = BlurMaskFilter(3f * d, BlurMaskFilter.Blur.NORMAL)
        c.drawPath(gp, g)
        c.restore()

        // garis gelap tipis di dalam tepi
        val db = RectF(box)
        db.inset(1.6f * d, 1.6f * d)
        val dp = Path()
        dp.addRoundRect(db, r - 1.6f * d, r - 1.6f * d, Path.Direction.CW)
        val dk = Paint(Paint.ANTI_ALIAS_FLAG)
        dk.style = Paint.Style.STROKE
        dk.strokeWidth = 0.9f * d
        dk.color = black(0.08f + 0.10f * l)
        c.drawPath(dp, dk)

        // rim specular
        val sw = 1.15f * d
        val rb = RectF(box)
        rb.inset(sw / 2f, sw / 2f)
        val rim = Path()
        rim.addRoundRect(rb, r - sw / 2f, r - sw / 2f, Path.Direction.CW)
        val rp = Paint(Paint.ANTI_ALIAS_FLAG)
        rp.style = Paint.Style.STROKE
        rp.strokeWidth = sw
        rp.shader = LinearGradient(
            box.left, box.top, box.right, box.bottom,
            intArrayOf(white(0.85f), white(0.16f), white(0.10f), white(0.62f)),
            floatArrayOf(0f, 0.30f, 0.70f, 1f), Shader.TileMode.CLAMP
        )
        c.drawPath(rim, rp)
        return out
    }
}

/**
 * Renderer GPU (AGSL RuntimeShader, Android 13+/API 33). Menghitung lensa tepi, dispersi warna,
 * rim specular/fresnel dan tint adaptif per piksel setiap frame. Di Android 12 (API 31/32, mis. Android Go)
 * AGSL tidak tersedia, jadi dipakai LiquidGlass.build() (hasil panggang di CPU).
 */
@TargetApi(33)
class LiquidGlassShader(backdrop: Bitmap, w: Int, h: Int, m: Int, clear: Int, d: Float) {
    private val rs = android.graphics.RuntimeShader(SRC)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val bw = backdrop.width
    val bh = backdrop.height

    init {
        val r = w / 2f
        val zone = LiquidGlass.ZONE * w
        val lum = LiquidGlass.lum(backdrop)
        rs.setInputShader("bg", android.graphics.BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        rs.setFloatUniform("pa", m + r, m + r)
        rs.setFloatUniform("pb", m + r, m + h - r)
        rs.setFloatUniform("rad", r)
        rs.setFloatUniform("zone", zone)
        rs.setFloatUniform("amp", LiquidGlass.AMP * zone)
        rs.setFloatUniform("disp", 0.07f)
        rs.setFloatUniform("tint", LiquidGlass.tint(clear, true, lum))
        rs.setFloatUniform("lum", lum)
        rs.setFloatUniform("light", -0.6f, -0.8f)
        rs.setFloatUniform("boost", 1f)
        rs.setFloatUniform("px", d)
        paint.shader = rs
    }

    /** gambar di koordinat lokal bitmap (kanvas sudah digeser ke pojok kiri-atas margin) */
    fun draw(c: Canvas, boost: Float) {
        rs.setFloatUniform("boost", boost)
        c.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), paint)
    }

    companion object {
        const val SRC = """
uniform shader bg;
uniform float2 pa;
uniform float2 pb;
uniform float rad;
uniform float zone;
uniform float amp;
uniform float disp;
uniform float tint;
uniform float lum;
uniform float2 light;
uniform float boost;
uniform float px;

float sdCap(float2 p) {
    float2 pap = p - pa;
    float2 ba = pb - pa;
    float h = clamp(dot(pap, ba) / dot(ba, ba), 0.0, 1.0);
    return length(pap - ba * h) - rad;
}

half4 main(float2 fc) {
    float sd = sdCap(fc);
    float cov = clamp(0.5 - sd, 0.0, 1.0);
    if (cov <= 0.0) { return half4(0.0); }
    float depth = -sd;
    float2 g = float2(sdCap(fc + float2(1.0, 0.0)) - sdCap(fc - float2(1.0, 0.0)),
                      sdCap(fc + float2(0.0, 1.0)) - sdCap(fc - float2(0.0, 1.0)));
    float gl = length(g);
    float2 n = gl > 0.0001 ? g / gl : float2(0.0, 0.0);
    float t = clamp(1.0 - depth / zone, 0.0, 1.0);
    float sh = amp * boost * t * t;
    float3 col;
    col.r = bg.eval(fc + n * sh * (1.0 + disp)).r;
    col.g = bg.eval(fc + n * sh).g;
    col.b = bg.eval(fc + n * sh * (1.0 - disp)).b;
    float gray = dot(col, float3(0.299, 0.587, 0.114));
    col = mix(float3(gray), col, 0.82);
    col = mix(col, float3(1.0), tint);
    col = col * (1.0 - 0.10 * (1.0 - smoothstep(0.0, zone, depth)));
    float rimW = 1.0 - smoothstep(0.0, 1.8 * px, depth);
    float ld = dot(n, light);
    float spec = pow(clamp(abs(ld), 0.0, 1.0), 2.0);
    float fres = pow(t, 3.0);
    float rim = rimW * (0.30 + 0.70 * spec) + fres * 0.10 * (0.5 + 0.5 * ld);
    col = clamp(col + float3(rim), 0.0, 1.0);
    return half4(half3(col * cov), half(cov));
}
"""
    }
}
