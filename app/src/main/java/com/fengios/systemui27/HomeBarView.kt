package com.fengios.systemui27

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sign

/**
 * Home indicator iOS. Selalu menganimasikan sentuhan (membesar, mengikuti jari dengan efek karet,
 * memantul balik). Aksi sistem hanya dijalankan bila canAct() = true.
 * Naik = Home, naik + tahan = Recent, geser samping = pindah ke app sebelumnya.
 */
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

    private var ox = 0f      // geser horizontal (px)
    private var oy = 0f      // naik (px)
    private var press = 0f
    private var pulse = 0f
    private var hidden = 0f

    var onHome: (() -> Unit)? = null
    var onRecents: (() -> Unit)? = null
    var onSwitch: (() -> Unit)? = null
    var onTouch: ((Boolean) -> Unit)? = null
    var canAct: () -> Boolean = { true }
    var gHome = true
    var gRecents = true
    var gSwitch = true
    var haptics = true

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var hideAnim: ValueAnimator? = null
    private var aOx: ValueAnimator? = null
    private var aOy: ValueAnimator? = null
    private var aPress: ValueAnimator? = null
    private var aPulse: ValueAnimator? = null
    private var isHidden = false

    private fun anim(from: Float, to: Float, ms: Long, ip: TimeInterpolator, set: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = ip
            addUpdateListener { set(from + (to - from) * (it.animatedValue as Float)) }
            start()
        }

    fun setHidden(h: Boolean, animate: Boolean = true) {
        if (h == isHidden && animate) return
        isHidden = h
        hideAnim?.cancel()
        val to = if (h) 1f else 0f
        if (!animate) { hidden = to; invalidate(); return }
        hideAnim = anim(hidden, to, if (h) 380 else 420, if (h) DecelerateInterpolator(1.6f) else Spring(0.7f, 15f)) {
            hidden = it; invalidate()
        }
    }

    private fun rubber(x: Float, c: Float): Float = sign(x) * c * (1f - exp(-abs(x) / c))

    private fun tick(kind: Int) {
        if (haptics) performHapticFeedback(kind)
    }

    private fun doPulse() {
        aPulse?.cancel()
        aPulse = anim(1f, 0f, 520, Spring(0.45f, 14f)) { pulse = it; invalidate() }
    }

    override fun onDraw(c: Canvas) {
        if (Color.alpha(bgColor) > 0) {
            p.color = bgColor
            val r = height / 2f
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        }
        val lift = (abs(oy) / dp(14f)).coerceIn(0f, 1f)
        val side = (abs(ox) / dp(26f)).coerceIn(0f, 1f)
        val s = 1f + 0.07f * press + 0.12f * lift + 0.05f * side + 0.10f * pulse
        val lw = dp(lineW) * s
        val th = dp(thick) * (1f + 0.18f * press + 0.12f * pulse)
        val cx = width / 2f + ox
        val cy = height - dp(8f) - th / 2 - oy + dp(26f) * hidden
        p.color = lineColor
        p.alpha = (255 * (1f - hidden)).toInt().coerceIn(0, 255)
        c.drawRoundRect(cx - lw / 2, cy - th / 2, cx + lw / 2, cy + th / 2, th / 2, th / 2, p)
    }

    private var x0 = 0f
    private var y0 = 0f
    private var ax = 0f
    private var ay = 0f
    private var armed = false
    private var crossed = false
    private var recentsFired = false
    private val holdRun = Runnable {
        recentsFired = true
        doPulse()
        tick(if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
        if (canAct() && gRecents) onRecents?.invoke()
    }

    private fun settle() {
        aOx?.cancel(); aOy?.cancel(); aPress?.cancel()
        aOx = anim(ox, 0f, 620, Spring(0.5f, 15f)) { ox = it; invalidate() }
        aOy = anim(oy, 0f, 620, Spring(0.5f, 15f)) { oy = it; invalidate() }
        aPress = anim(press, 0f, 280, DecelerateInterpolator()) { press = it; invalidate() }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val trig = dp(55f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.rawX; y0 = e.rawY
                armed = false; crossed = false; recentsFired = false
                aOx?.cancel(); aOy?.cancel(); aPress?.cancel()
                onTouch?.invoke(true)
                tick(HapticFeedbackConstants.VIRTUAL_KEY)
                aPress = anim(press, 1f, 380, Spring(0.62f, 16f)) { press = it; invalidate() }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - x0
                val dy = y0 - e.rawY
                ox = rubber(dx, dp(26f))
                oy = rubber(dy.coerceAtLeast(-dp(6f)), dp(14f))
                invalidate()
                if (dy >= trig && !crossed) {
                    crossed = true
                    tick(HapticFeedbackConstants.CLOCK_TICK)
                } else if (dy < trig * 0.7f) crossed = false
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
                    if (dy >= trig) {
                        doPulse()
                        tick(if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.KEYBOARD_TAP)
                        if (canAct() && gHome) onHome?.invoke()
                    } else if (abs(dx) > dp(70f) && abs(dx) > abs(dy)) {
                        doPulse()
                        tick(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (canAct() && gSwitch) onSwitch?.invoke()
                    }
                }
                settle()
                onTouch?.invoke(false)
                return true
            }
        }
        return true
    }
}
