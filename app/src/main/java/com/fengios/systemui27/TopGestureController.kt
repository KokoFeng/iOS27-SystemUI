package com.fengios.systemui27

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * Gesture status bar ala iOS: tarik turun dari kiri/tengah = Notifikasi, dari kanan = Pusat Kontrol (Quick Settings).
 * Jendelanya setipis status bar; status bar ikut tertarik dengan efek karet.
 */
class TopGestureController(
    private val svc: AccessibilityService,
    private val cfg: Cfg,
    private val wm: WindowManager,
    private val status: () -> StatusBarView?
) {
    private class TouchView(ctx: Context) : View(ctx) {
        var onDown: ((Float) -> Unit)? = null
        var onMoveY: ((Float) -> Unit)? = null
        var onUp: (() -> Unit)? = null
        var onTrigger: ((Boolean) -> Unit)? = null
        var onPanelMove: ((Float) -> Unit)? = null
        var onPanelUp: ((Float) -> Unit)? = null
        var panelActive = false
        private var vt: android.view.VelocityTracker? = null
        private var x0 = 0f
        private var y0 = 0f
        private var fired = false
        private val d = resources.displayMetrics.density

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; fired = false; panelActive = false; vt?.recycle(); vt = android.view.VelocityTracker.obtain(); vt?.addMovement(e); onDown?.invoke(e.rawX) }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - y0
                    vt?.addMovement(e)
                    onMoveY?.invoke(dy)
                    if (panelActive) onPanelMove?.invoke(dy)
                    if (!fired && dy > 20f * d && abs(e.rawX - x0) < dy * 1.6f) {
                        fired = true
                        onTrigger?.invoke(x0 > resources.displayMetrics.widthPixels * 0.62f)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (panelActive) {
                        vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                        onPanelUp?.invoke(vt?.yVelocity ?: 0f)
                        panelActive = false
                    }
                    vt?.recycle(); vt = null
                    onUp?.invoke()
                }
            }
            return true
        }
    }

    var panels: PanelController? = null
    private var view: TouchView? = null
    private var lp: WindowManager.LayoutParams? = null

    private fun rubber(x: Float, c: Float) = sign(x) * c * (1f - exp(-abs(x) / c))

    fun ensure(enabled: Boolean, heightPx: Int) {
        if (!enabled) { remove(); return }
        var p = lp
        if (view == null || p == null) {
            p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, heightPx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            )
            p.gravity = Gravity.TOP
            p.layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            lp = p
            val v = TouchView(svc)
            val dens = svc.resources.displayMetrics.density
            v.onDown = { _ -> if (cfg.haptic) v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
            v.onMoveY = { dy -> status()?.pullBy(rubber(dy.coerceAtLeast(0f), 18f * dens) * 0.55f) }
            v.onUp = { status()?.springBack() }
            v.onPanelMove = { dy -> panels?.drag(dy) }
            v.onPanelUp = { vy -> panels?.release(vy) }
            v.onTrigger = { right ->
                if (cfg.haptic) v.performHapticFeedback(
                    if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.KEYBOARD_TAP
                )
                val pc = panels
                if (cfg.panels && pc != null) {
                    v.panelActive = true
                    pc.begin(right)
                } else svc.performGlobalAction(
                    if (right) AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                    else AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                )
            }
            view = v
            wm.addView(v, p)
        }
        p.height = heightPx
        runCatching { wm.updateViewLayout(view, p) }
    }

    fun remove() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null; lp = null
    }
}
