package com.fengios.systemui27

import android.accessibilityservice.AccessibilityService
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator

/**
 * Navigation bar iOS (home indicator) — terpisah dari status bar.
 * Jendela overlay-nya KECIL (sekitar garis saja), jadi ikon panah/keyboard di bar bawah
 * dan seluruh area keyboard tetap bisa disentuh.
 * Pada mode gesture Android, jendela dibuat NOT_TOUCHABLE sehingga gesture sistem tetap berjalan.
 */
class NavBarController(
    private val svc: AccessibilityService,
    private val cfg: Cfg,
    private val wm: WindowManager
) {
    private val h = Handler(Looper.getMainLooper())
    private val d = svc.resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    var view: HomeBarView? = null
        private set
    private var lp: WindowManager.LayoutParams? = null
    private var anim: ValueAnimator? = null
    private var onLauncher = false

    /** tinggi jendela (px) — dipakai service untuk mengambil sampel warna tepat di atasnya */
    var heightPx = dp(30f).toInt()
        private set
    var widthPx = dp(180f).toInt()
        private set

    /** 0 = tombol 3, 1 = 2 tombol, 2 = gesture */
    private fun navMode() =
        runCatching { Settings.Secure.getInt(svc.contentResolver, "navigation_mode", 2) }.getOrDefault(2)

    /**
     * apakah aksi (Home/Recent/pindah app) dijalankan oleh kita.
     * Otomatis = aktif juga pada gesture Android: jendela garis menerima sentuhan (untuk animasi) sehingga
     * gesture sistem di area itu tidak sampai ke sistem; karena itu aksinya harus kita jalankan sendiri.
     */
    private fun acts(): Boolean = cfg.ownGesture != 2

    /** jendela menerima sentuhan bila menjalankan aksi atau animasi sentuhan aktif */
    private fun touchable(): Boolean = acts() || cfg.touchAnim

    fun ensure() {
        if (!cfg.nav) { remove(); return }
        val line = dp(cfg.lineW.toFloat())
        widthPx = maxOf(line + dp(44f), dp(170f)).toInt()
        heightPx = dp(36f).toInt()
        val touch = touchable()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

        var p = lp
        if (view == null || p == null) {
            p = WindowManager.LayoutParams(
                widthPx, heightPx, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT
            )
            p.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            p.layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            lp = p
            val v = HomeBarView(svc)
            v.onHome = { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }
            v.onRecents = { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }
            v.onSwitch = {
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                h.postDelayed({ svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }, 170)
            }
            v.onTouch = { down ->
                h.removeCallbacks(rehide)
                if (down) view?.setHidden(false) else h.postDelayed(rehide, 1600)
            }
            view = v
            wm.addView(v, p)
        }
        p.width = widthPx
        p.height = heightPx
        p.flags = flags
        view?.let {
            it.thick = cfg.lineThick.toFloat()
            it.lineW = cfg.lineW.toFloat()
            it.canAct = { acts() }
            it.gHome = cfg.gHome; it.gRecents = cfg.gRecents; it.gSwitch = cfg.gSwitch
            it.haptics = cfg.haptic
        }
        runCatching { wm.updateViewLayout(view, p) }
        applyLauncher()
    }

    private val rehide = Runnable { applyLauncher() }

    fun setOnLauncher(v: Boolean) {
        onLauncher = v
        applyLauncher()
    }

    private fun applyLauncher() {
        view?.setHidden(onLauncher && cfg.hideOnLauncher)
    }

    /** line = warna garis, patch = warna tambalan penutup pill bawaan */
    fun setColors(line: Int, patch: Int, animate: Boolean) {
        val v = view ?: return
        anim?.cancel()
        val l0 = v.lineColor
        val p0 = v.bgColor
        if (!animate) { v.lineColor = line; v.bgColor = patch; return }
        val ev = ArgbEvaluator()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                v.lineColor = ev.evaluate(f, l0, line) as Int
                v.bgColor = ev.evaluate(f, p0, patch) as Int
            }
            start()
        }
    }

    fun remove() {
        h.removeCallbacksAndMessages(null)
        view?.let { runCatching { wm.removeView(it) } }
        view = null; lp = null
    }
}
