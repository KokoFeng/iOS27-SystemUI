package com.fengios.systemui27

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.exp

/** Usap dari tepi kiri = Kembali, dengan gelembung panah yang mengikuti jari (seperti iOS). */
class EdgeBackController(
    private val svc: AccessibilityService,
    private val cfg: Cfg,
    private val wm: WindowManager
) {
    private val d = svc.resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private class Bubble(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val s = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
        }
        var prog = 0f      // 0..1
        var cy = 0f
        var pop = 0f       // 0..1 saat berhasil
        private var anim: ValueAnimator? = null

        fun update(progress: Float, y: Float) { prog = progress; cy = y; invalidate() }

        fun release(done: Boolean) {
            anim?.cancel()
            val from = prog
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (done) 260L else 420L
                interpolator = if (done) android.view.animation.DecelerateInterpolator() else Spring(0.6f, 15f)
                addUpdateListener {
                    val f = it.animatedValue as Float
                    if (done) pop = f else prog = from * (1f - f)
                    invalidate()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: android.animation.Animator) { prog = 0f; pop = 0f; invalidate() }
                })
                start()
            }
        }

        override fun onDraw(c: Canvas) {
            if (prog <= 0.001f && pop <= 0f) return
            val r = 21f * d * (1f + 0.25f * pop)
            val cx = -r + (r * 2.1f) * prog.coerceIn(0f, 1.1f)
            val al = ((1f - pop) * (prog.coerceIn(0f, 1f) * 1.6f).coerceIn(0f, 1f) * 255).toInt()
            p.color = Color.argb((al * 0.88f).toInt(), 38, 38, 42)
            c.drawCircle(cx, cy, r, p)
            s.alpha = al
            s.strokeWidth = 2.6f * d
            val a = r * 0.34f
            val path = Path()
            path.moveTo(cx + a * 0.45f, cy - a * 1.15f); path.lineTo(cx - a * 0.55f, cy); path.lineTo(cx + a * 0.45f, cy + a * 1.15f)
            c.drawPath(path, s)
        }
    }

    private class Strip(ctx: Context) : View(ctx) {
        var onProgress: ((Float, Float) -> Unit)? = null
        var onEnd: ((Boolean) -> Unit)? = null
        var onFire: (() -> Unit)? = null
        private val d = resources.displayMetrics.density
        private var x0 = 0f
        private var fired = false

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; fired = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - x0).coerceAtLeast(0f)
                    val prog = (1f - exp(-dx / (60f * d))) * 1.25f
                    onProgress?.invoke(prog, e.y)
                    if (!fired && dx > 72f * d) { fired = true; onFire?.invoke() }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onEnd?.invoke(fired)
            }
            return true
        }
    }

    private var strip: Strip? = null
    private var bubble: Bubble? = null
    private var slp: WindowManager.LayoutParams? = null
    private var blp: WindowManager.LayoutParams? = null

    private fun flags(touch: Boolean) = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

    fun ensure(enabled: Boolean) {
        if (!enabled) { remove(); return }
        val h = (svc.resources.displayMetrics.heightPixels * 0.5f).toInt()
        if (strip == null) {
            val bl = WindowManager.LayoutParams(
                dp(110f).toInt(), h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags(false), PixelFormat.TRANSLUCENT
            )
            bl.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            val b = Bubble(svc)
            blp = bl; bubble = b
            wm.addView(b, bl)

            val sl = WindowManager.LayoutParams(
                dp(16f).toInt(), h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags(true), PixelFormat.TRANSLUCENT
            )
            sl.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            val v = Strip(svc)
            v.onProgress = { p, y -> bubble?.update(p, y) }
            v.onFire = {
                if (cfg.haptic) v.performHapticFeedback(
                    if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.KEYBOARD_TAP
                )
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
            v.onEnd = { done -> bubble?.release(done) }
            slp = sl; strip = v
            wm.addView(v, sl)
        } else {
            slp?.height = h; blp?.height = h
            runCatching { wm.updateViewLayout(strip, slp) }
            runCatching { wm.updateViewLayout(bubble, blp) }
        }
    }

    fun remove() {
        strip?.let { runCatching { wm.removeView(it) } }
        bubble?.let { runCatching { wm.removeView(it) } }
        strip = null; bubble = null; slp = null; blp = null
    }
}
