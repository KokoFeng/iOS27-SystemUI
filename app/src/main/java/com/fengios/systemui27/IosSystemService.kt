package com.fengios.systemui27

import android.Manifest
import android.annotation.TargetApi
import android.accessibilityservice.AccessibilityService
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.PhoneStateListener
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class IosSystemService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var cfg: Cfg

    private var sv: StatusBarView? = null
    private var nv: HomeBarView? = null
    private var slp: WindowManager.LayoutParams? = null
    private var nlp: WindowManager.LayoutParams? = null

    // ---- state ----
    private var curPkg = ""
    private var homePkgs: Set<String> = emptySet()
    private var topColor = Color.BLACK
    private var botColor = Color.BLACK
    private var navCoverH = 0
    private var screenOn = true
    private var lastPlugged = false
    private var batPct = 100
    private var chg = false
    private var psave = false
    private var sigLvl = 4
    private var baseType = 0
    private var overrideType = 0
    private var netT = ""
    private var wifiConnected = false
    private var wifiRssi = Int.MIN_VALUE

    private var colorAnim: ValueAnimator? = null
    private var islandAnim: ValueAnimator? = null
    private var shotBusy = false

    private var rcv: BroadcastReceiver? = null
    private var cm: ConnectivityManager? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var tel: TelephonyManager? = null
    private var telCb: Any? = null
    private var psl: PhoneStateListener? = null

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun dpi(v: Int) = dp(v.toFloat()).toInt()
    private val land get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private fun lum(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    private fun sysDim(name: String, def: Int): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else def
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onServiceConnected() {
        super.onServiceConnected()
        cfg = Cfg(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        homePkgs = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
        ).map { it.activityInfo.packageName }.toSet()
        registerRcv()
        registerNet()
        registerTel()
        cfg.sp.registerOnSharedPreferenceChangeListener(this)
        applyAll()
        h.postDelayed(ticker, 1500)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val p = e.packageName?.toString() ?: return
        val cn = e.className?.toString() ?: ""
        if (p == "com.android.systemui" || p == packageName || cn.startsWith("android.widget.")) return
        if (p.contains("inputmethod") || p.contains("keyboard")) return
        curPkg = p
        updateLauncherState()
        h.removeCallbacks(sampleRun)
        h.postDelayed(sampleRun, 350)
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        h.postDelayed({ applyAll() }, 200)
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        if (::cfg.isInitialized) runCatching { cfg.sp.unregisterOnSharedPreferenceChangeListener(this) }
        runCatching { rcv?.let { unregisterReceiver(it) } }
        runCatching { netCb?.let { cm?.unregisterNetworkCallback(it) } }
        unregisterTel()
        sv?.let { runCatching { wm.removeView(it) } }
        nv?.let { runCatching { wm.removeView(it) } }
        sv = null; nv = null
        if (::cfg.isInitialized) restoreStock()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ prefs

    private val applyRun = Runnable { applyAll() }

    override fun onSharedPreferenceChanged(sp: SharedPreferences, key: String?) {
        if (key == "permTick") { unregisterTel(); registerTel() }
        h.removeCallbacks(applyRun)
        h.postDelayed(applyRun, 80)
    }

    // ------------------------------------------------------------------ build windows

    private fun applyAll() {
        if (!::cfg.isInitialized) return
        ensureStatus()
        ensureNav()
        pushAll()
        applyColors(false)
        updateLauncherState()
        stockIcons()
        h.removeCallbacks(sampleRun)
        h.postDelayed(sampleRun, 200)
    }

    private fun overlayFlags() = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

    private fun cutoutMode() =
        if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES

    private fun ensureStatus() {
        if (!cfg.status) {
            sv?.let { runCatching { wm.removeView(it) } }
            sv = null; slp = null
            return
        }
        val sys = sysDim("status_bar_height", dpi(24))
        val sh = if (land) minOf(sys, dpi(28)) else sys
        val glass = cfg.bgMode == 2 && Build.VERSION.SDK_INT >= 31 && wm.isCrossWindowBlurEnabled
        val wh = if (cfg.island && !land && !glass) maxOf(sh, dpi(cfg.islandTop + cfg.islandH + 10)) else sh

        var lp = slp
        if (sv == null || lp == null) {
            lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, wh,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                overlayFlags() or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = cutoutMode()
            slp = lp
            val v = StatusBarView(this)
            sv = v
            wm.addView(v, lp)
        }
        lp.height = wh
        if (glass) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            if (Build.VERSION.SDK_INT >= 31) lp.blurBehindRadius = 28
        } else {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            if (Build.VERSION.SDK_INT >= 31) lp.blurBehindRadius = 0
        }
        sv?.statusH = sh.toFloat()
        sv?.visibility = if (land && cfg.hideLandscape) View.INVISIBLE else View.VISIBLE
        runCatching { wm.updateViewLayout(sv, lp) }
    }

    private fun ensureNav() {
        if (!cfg.nav) {
            nv?.let { runCatching { wm.removeView(it) } }
            nv = null; nlp = null
            return
        }
        val mode = runCatching { Settings.Secure.getInt(contentResolver, "navigation_mode", 0) }.getOrDefault(0)
        val gestH = sysDim("navigation_bar_gesture_height", dpi(24))
        val barH = sysDim("navigation_bar_height", dpi(48))
        val ch = maxOf(if (mode == 2 || land) gestH else barH, dpi(30))
        navCoverH = ch

        var lp = nlp
        if (nv == null || lp == null) {
            lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, ch,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                overlayFlags(), PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.BOTTOM
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = cutoutMode()
            nlp = lp
            val v = HomeBarView(this)
            v.onHome = { performGlobalAction(GLOBAL_ACTION_HOME) }
            v.onRecents = { performGlobalAction(GLOBAL_ACTION_RECENTS) }
            v.onBack = { performGlobalAction(GLOBAL_ACTION_BACK) }
            v.onTouch = { down ->
                h.removeCallbacks(rehide)
                if (down) nv?.setHidden(false) else h.postDelayed(rehide, 1600)
            }
            nv = v
            wm.addView(v, lp)
        }
        lp.height = ch
        runCatching { wm.updateViewLayout(nv, lp) }
    }

    private val rehide = Runnable { updateLauncherState() }

    private fun updateLauncherState() {
        val onLauncher = curPkg in homePkgs
        nv?.setHidden(onLauncher && cfg.hideOnLauncher)
    }

    private fun pushAll() {
        sv?.let {
            it.timeText = timeStr()
            it.signal = sigLvl
            it.netType = netT
            it.wifi = wifiLevel()
            it.battery = batPct
            it.charging = chg
            it.powerSave = psave
            it.percentInside = cfg.percentInside
            it.island = cfg.island
            it.islandW = cfg.islandW.toFloat()
            it.islandH = cfg.islandH.toFloat()
            it.islandTop = cfg.islandTop.toFloat()
            it.landscape = land
            it.invalidate()
        }
        nv?.let {
            it.thick = cfg.lineThick.toFloat()
            it.lineW = cfg.lineW.toFloat()
        }
    }

    // ------------------------------------------------------------------ warna otomatis

    private fun iconFor(bg: Int) = when (cfg.iconMode) {
        1 -> Color.WHITE
        2 -> Color.BLACK
        else -> if (lum(bg) < 0.5f) Color.WHITE else Color.BLACK
    }

    private fun applyColors(animate: Boolean) {
        val s = sv
        val n = nv
        val sIcon = iconFor(topColor)
        val nIcon = iconFor(botColor)
        val rgbTop = topColor and 0x00FFFFFF
        val rgbBot = botColor and 0x00FFFFFF
        val sBg = when (cfg.bgMode) {
            0 -> rgbTop
            1 -> rgbTop or (0xFF shl 24)
            else -> rgbTop or (0x55 shl 24)
        }
        val nBg = if (cfg.navCover) rgbBot or (0xFF shl 24) else rgbBot
        colorAnim?.cancel()
        val sI0 = s?.iconColor ?: sIcon
        val sB0 = s?.bgColor ?: sBg
        val nI0 = n?.lineColor ?: nIcon
        val nB0 = n?.bgColor ?: nBg
        if (!animate) {
            s?.iconColor = sIcon; s?.bgColor = sBg; s?.invalidate()
            n?.lineColor = nIcon; n?.bgColor = nBg
            return
        }
        val ev = ArgbEvaluator()
        colorAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                s?.let { v ->
                    v.iconColor = ev.evaluate(f, sI0, sIcon) as Int
                    v.bgColor = ev.evaluate(f, sB0, sBg) as Int
                    v.invalidate()
                }
                n?.let { v ->
                    v.lineColor = ev.evaluate(f, nI0, nIcon) as Int
                    v.bgColor = ev.evaluate(f, nB0, nBg) as Int
                }
            }
            start()
        }
    }

    private fun needSample() =
        (cfg.status && (cfg.bgMode != 0 || cfg.iconMode == 0)) ||
                (cfg.nav && (cfg.navCover || cfg.iconMode == 0))

    private val sampleRun = Runnable { sample() }
    private val ticker = object : Runnable {
        override fun run() {
            if (screenOn) sample()
            h.postDelayed(this, 3000)
        }
    }

    private fun sample() {
        if (Build.VERSION.SDK_INT < 30 || shotBusy || !screenOn || !needSample()) return
        shotBusy = true
        try {
            shoot()
        } catch (_: Throwable) {
            shotBusy = false
        }
    }

    @TargetApi(30)
    private fun shoot() {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                try {
                    val hb = r.hardwareBuffer
                    val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                    if (hw != null) {
                        val bmp = hw.copy(Bitmap.Config.ARGB_8888, false)
                        hw.recycle()
                        if (bmp != null) {
                            analyse(bmp)
                            bmp.recycle()
                        }
                    }
                    hb.close()
                } catch (_: Throwable) {
                } finally {
                    shotBusy = false
                }
            }

            override fun onFailure(errorCode: Int) {
                shotBusy = false
            }
        })
    }

    private fun avg(b: Bitmap, y0: Int, y1: Int): Int {
        val hh = b.height
        val ya = y0.coerceIn(0, hh - 1)
        val yb = y1.coerceIn(ya, hh - 1)
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        val stepX = maxOf(1, b.width / 24)
        var x = stepX / 2
        while (x < b.width) {
            var y = ya
            while (y <= yb) {
                val c = b.getPixel(x, y)
                r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++
                y += 2
            }
            x += stepX
        }
        if (n == 0) return Color.BLACK
        return Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
    }

    private fun analyse(b: Bitmap) {
        val statusPx = sv?.statusH?.toInt() ?: dpi(48)
        val top = avg(b, statusPx + dpi(2), statusPx + dpi(10))
        val bot = avg(b, b.height - navCoverH - dpi(10), b.height - navCoverH - dpi(2))
        h.post {
            val diff = Math.abs(Color.red(top) - Color.red(topColor)) + Math.abs(Color.green(top) - Color.green(topColor)) +
                    Math.abs(Color.blue(top) - Color.blue(topColor)) + Math.abs(Color.red(bot) - Color.red(botColor)) +
                    Math.abs(Color.green(bot) - Color.green(botColor)) + Math.abs(Color.blue(bot) - Color.blue(botColor))
            if (diff > 18) {
                topColor = top; botColor = bot
                applyColors(true)
            }
        }
    }

    // ------------------------------------------------------------------ data real-time

    private fun timeStr(): String {
        val f = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm"
        return SimpleDateFormat(f, Locale.getDefault()).format(Date())
    }

    private fun wifiLevel(): Int {
        if (!wifiConnected) return 0
        val r = wifiRssi
        return if (r == Int.MIN_VALUE || r == 0 || r >= -60) 3 else if (r >= -72) 2 else 1
    }

    private fun registerRcv() {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(WifiManager.RSSI_CHANGED_ACTION)
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_ON -> { screenOn = true; sample() }
                    Intent.ACTION_SCREEN_OFF -> screenOn = false
                    Intent.ACTION_BATTERY_CHANGED -> battery(i)
                    WifiManager.RSSI_CHANGED_ACTION -> {
                        wifiRssi = i.getIntExtra(WifiManager.EXTRA_NEW_RSSI, wifiRssi)
                        pushWifi()
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        psave = (getSystemService(POWER_SERVICE) as PowerManager).isPowerSaveMode
                        sv?.let { it.powerSave = psave; it.invalidate() }
                    }
                    else -> sv?.let { it.timeText = timeStr(); it.invalidate() }
                }
            }
        }
        rcv = r
        val sticky = if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(r, f)
        psave = (getSystemService(POWER_SERVICE) as PowerManager).isPowerSaveMode
        sticky?.let { battery(it) }
    }

    private fun battery(i: Intent) {
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        batPct = if (lvl < 0) 100 else (lvl * 100f / sc).roundToInt()
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        chg = plugged
        sv?.let {
            it.battery = batPct; it.charging = chg; it.powerSave = psave; it.invalidate()
        }
        if (plugged && !lastPlugged) showIsland("$batPct%")
        lastPlugged = plugged
    }

    private fun pushWifi() {
        sv?.let { it.wifi = wifiLevel(); it.invalidate() }
    }

    private fun pushNet() {
        sv?.let { it.signal = sigLvl; it.netType = netT; it.invalidate() }
    }

    private fun registerNet() {
        val c = getSystemService(ConnectivityManager::class.java) ?: return
        cm = c
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                wifiConnected = true
                if (Build.VERSION.SDK_INT >= 29) {
                    val s = caps.signalStrength
                    if (s != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) wifiRssi = s
                }
                pushWifi()
            }

            override fun onLost(n: Network) {
                wifiConnected = false
                pushWifi()
            }
        }
        netCb = cb
        runCatching { c.registerNetworkCallback(req, cb, h) }
    }

    private fun label(): String {
        if (overrideType == 3 || overrideType == 4) return "5G" // NR_NSA / NR_ADVANCED
        return when (baseType) {
            20 -> "5G"
            13, 19 -> "LTE"
            3, 8, 9, 10, 15, 17 -> "3G"
            1, 2, 16 -> "E"
            else -> ""
        }
    }

    private fun registerTel() {
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        val t = getSystemService(TelephonyManager::class.java) ?: return
        tel = t
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val cb = TelCb()
                telCb = cb
                t.registerTelephonyCallback(mainExecutor, cb)
            } else {
                @Suppress("DEPRECATION")
                val l = object : PhoneStateListener() {
                    override fun onSignalStrengthsChanged(s: SignalStrength) {
                        sigLvl = s.level; pushNet()
                    }

                    override fun onDataConnectionStateChanged(state: Int, networkType: Int) {
                        baseType = if (state == TelephonyManager.DATA_CONNECTED) networkType else 0
                        netT = label(); pushNet()
                    }
                }
                psl = l
                @Suppress("DEPRECATION")
                t.listen(l, PhoneStateListener.LISTEN_SIGNAL_STRENGTHS or PhoneStateListener.LISTEN_DATA_CONNECTION_STATE)
            }
        }
    }

    private fun unregisterTel() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                (telCb as? TelephonyCallback)?.let { tel?.unregisterTelephonyCallback(it) }
            } else {
                @Suppress("DEPRECATION")
                psl?.let { tel?.listen(it, PhoneStateListener.LISTEN_NONE) }
            }
        }
        telCb = null; psl = null
    }

    @TargetApi(31)
    private inner class TelCb : TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener,
        TelephonyCallback.DataConnectionStateListener,
        TelephonyCallback.DisplayInfoListener {
        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
            sigLvl = signalStrength.level; pushNet()
        }

        override fun onDataConnectionStateChanged(state: Int, networkType: Int) {
            baseType = if (state == TelephonyManager.DATA_CONNECTED) networkType else 0
            netT = label(); pushNet()
        }

        override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
            overrideType = telephonyDisplayInfo.overrideNetworkType
            netT = label(); pushNet()
        }
    }

    // ------------------------------------------------------------------ animasi Dynamic Island

    private val collapse = Runnable {
        val v = sv ?: return@Runnable
        islandAnim?.cancel()
        islandAnim = ValueAnimator.ofFloat(v.expand, 0f).apply {
            duration = 380
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { v.expand = it.animatedValue as Float }
            start()
        }
    }

    private fun showIsland(text: String) {
        val v = sv ?: return
        if (!cfg.island || land) return
        v.islandText = text
        islandAnim?.cancel()
        islandAnim = ValueAnimator.ofFloat(v.expand, 1f).apply {
            duration = 450
            interpolator = OvershootInterpolator(1.4f)
            addUpdateListener { v.expand = it.animatedValue as Float }
            start()
        }
        h.removeCallbacks(collapse)
        h.postDelayed(collapse, 2600)
    }

    // ------------------------------------------------------------------ ikon bawaan (opsional)

    private fun stockIcons() {
        if (cfg.hideStock) {
            runCatching {
                Settings.Secure.putString(
                    contentResolver, "icon_blacklist",
                    "clock,wifi,mobile,airplane,battery,volte,vowifi,hotspot"
                )
                cfg.put("stockSet", true)
            }
        } else restoreStock()
    }

    private fun restoreStock() {
        if (!cfg.b("stockSet", false)) return
        runCatching {
            Settings.Secure.putString(contentResolver, "icon_blacklist", null)
            cfg.put("stockSet", false)
        }
    }
}
