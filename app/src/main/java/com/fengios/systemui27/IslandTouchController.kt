package com.fengios.systemui27

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/** Jendela sentuh kecil persis di atas island saat ada aktivitas (tap, tahan, geser naik, tombol). Hilang saat island kosong. */
class IslandTouchController(private val ctx: Context, private val wm: WindowManager) {
    var engine: IslandEngine? = null
    private var view: View? = null
    private var lp: WindowManager.LayoutParams? = null

    fun update(r: RectF?) {
        if (r == null || engine == null) { remove(); return }
        val w = r.width().toInt().coerceAtLeast(1)
        val h = r.height().toInt().coerceAtLeast(1)
        var p = lp
        if (view == null || p == null) {
            p = WindowManager.LayoutParams(
                w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            p.gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            p.x = r.left.toInt(); p.y = r.top.toInt()
            lp = p
            val v = object : View(ctx) {
                override fun onTouchEvent(e: MotionEvent): Boolean = engine?.touch(e) ?: false
            }
            view = v
            runCatching { wm.addView(v, p) }
            return
        }
        p.x = r.left.toInt(); p.y = r.top.toInt(); p.width = w; p.height = h
        runCatching { wm.updateViewLayout(view, p) }
    }

    fun remove() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null; lp = null
    }
}
