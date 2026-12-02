package com.fengios.systemui27

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.abs
import kotlin.math.hypot

/** Home indicator iOS: garis membulat + gesture (naik = Home, naik-tahan = Recent, geser samping = Kembali). */
class HomeBarView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    var bgColor = Color.TRANSPARENT
        set(v) { field = v; invalidate() }
    var lineColor = Color.WHITE
        set(v) { field = v; invalidate() }
    var thick = 5f
        set(v) { field = v; invalidate() }
    var lineW = 134f
        set(v) { field = v; invalidate() }
    var lift = 0f
        set(v) { field = v; invalidate() }
    var press = 0f
        set(v) { field = v; invalidate() }
    var hidden = 0f
        set(v) { field = v; invalidate() }

    var onHome: (() -> Unit)? = null
    var onRecents: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onTouch: ((Boolean) -> Unit)? = null

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var hideAnim: ValueAnimator? = null
    private var liftAnim: ValueAnimator? = null
    private var pressAnim: ValueAnimator? = null
    private var isHidden = false

    private fun anim(from: Float, to: Float, ms: Long, ip: TimeInterpolator, set: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = ip
            addUpdateListener { set(it.animatedValue as Float) }
            start()
        }

    fun setHidden(h: Boolean, animate: Boolean = true) {
        if (h == isHidden && animate) return
        isHidden = h
        hideAnim?.cancel()
        val to = if (h) 1f else 0f
        if (!animate) { hidden = to; return }
        hideAnim = anim(hidden, to, if (h) 300 else 240, DecelerateInterpolator(1.6f)) { hidden = it }
    }

    override fun onDraw(c: Canvas) {
        if (Color.alpha(bgColor) > 0) {
            // tambalan kecil penutup pill bawaan Android, hanya seukuran jendela kecil ini
            p.color = bgColor
            val r = height / 2f
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        }
        val s = 1f + 0.06f * press + 0.10f * lift
        val lw = dp(lineW) * s
        val th = dp(thick) * (1f + 0.1f * press)
        val cx = width / 2f
        val cy = height - dp(8f) - th / 2 - dp(8f) * lift + dp(26f) * hidden
        p.color = lineColor
        p.alpha = (255 * (1f - hidden)).toInt().coerceIn(0, 255)
        c.drawRoundRect(cx - lw / 2, cy - th / 2, cx + lw / 2, cy + th / 2, th / 2, th / 2, p)
    }

    private var x0 = 0f
    private var y0 = 0f
    private var ax = 0f
    private var ay = 0f
    private var armed = false
    private var recentsFired = false
    private val holdRun = Runnable {
        recentsFired = true
        onRecents?.invoke()
    }

    private fun settle() {
        liftAnim?.cancel(); pressAnim?.cancel()
        liftAnim = anim(lift, 0f, 340, OvershootInterpolator(2.2f)) { lift = it }
        pressAnim = anim(press, 0f, 220, DecelerateInterpolator()) { press = it }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val trig = dp(55f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY
                armed = false; recentsFired = false
                liftAnim?.cancel(); pressAnim?.cancel()
                onTouch?.invoke(true)
                pressAnim = anim(press, 1f, 140, DecelerateInterpolator()) { press = it }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = y0 - e.rawY
                lift = (dy / dp(90f)).coerceIn(0f, 1f)
                if (dy >= trig && !recentsFired) {
                    if (!armed) {
                        armed = true; ax = e.rawX; ay = e.rawY
                        postDelayed(holdRun, 890)
                    } else if (hypot(e.rawX - ax, e.rawY - ay) > dp(10f)) {
                        ax = e.rawX; ay = e.rawY
                        removeCallbacks(holdRun)
                        postDelayed(holdRun, 890)
                    }
                } else if (dy < trig && armed && !recentsFired) {
                    armed = false
                    removeCallbacks(holdRun)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(holdRun)
                val dy = y0 - e.rawY
                val dx = e.rawX - x0
                if (e.actionMasked == MotionEvent.ACTION_UP && !recentsFired) {
                    if (dy >= trig) onHome?.invoke()
                    else if (abs(dx) > dp(70f) && abs(dx) > abs(dy)) onBack?.invoke()
                }
                settle()
                onTouch?.invoke(false)
                return true
            }
        }
        return true
    }
}
