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
import android.location.LocationManager
import android.media.AudioManager
import android.net.wifi.SupplicantState
import android.app.NotificationManager
import android.telephony.SubscriptionManager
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
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.AccelerateDecelerateInterpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class IosSystemService : AccessibilityService(), SharedPreferences.OnSharedPreferenceChangeListener {

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var cfg: Cfg

    private var sv: StatusBarView? = null
    private lateinit var nav: NavBarController
    private lateinit var top: TopGestureController
    private lateinit var edge: EdgeBackController
    private lateinit var vol: VolumeHudController
    private lateinit var at: AssistiveTouchController
    private lateinit var callScr: CallScreenController
    private lateinit var panelCtl: PanelController
    private var statusPx = 0
    private var slp: WindowManager.LayoutParams? = null

    // ---- state ----
    private var curPkg = ""
    private lateinit var islandTouch: IslandTouchController
    private lateinit var islandReply: IslandReplyController
    private var baseWh = 0
    private var glassMode = false
    private var homePkgs: Set<String> = emptySet()
    private var topColor = Color.BLACK
    private var botColor = Color.BLACK
    private var lastPct = 100
    private var screenOn = true
    private var lastPlugged = false
    private var batPct = 100
    private var chg = false
    private var psave = false
    private var sigLvl = 4
    private var sig2Lvl = -2
    private var dataSub = -1
    private var air = false
    private var silentS = false
    private var dndS = false
    private var locS = false
    private var btS = false
    private var vpnS = false
    private var cbWifi = false
    private var vpnCb: ConnectivityManager.NetworkCallback? = null
    private val telRegs = ArrayList<Pair<TelephonyManager, Any>>()
    private var baseType = 0
    private var overrideType = 0
    private var netT = ""
    private var wifiConnected = false
    private var wifiRssi = Int.MIN_VALUE

    private var colorAnim: ValueAnimator? = null
    private var shotBusy = false

    private var rcv: BroadcastReceiver? = null
    private var cm: ConnectivityManager? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var tel: TelephonyManager? = null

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
        if (!Guard.ok(this, true)) { disableSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        nav = NavBarController(this, cfg, wm)
        top = TopGestureController(this, cfg, wm) { sv }
        edge = EdgeBackController(this, cfg, wm)
        vol = VolumeHudController(this, cfg, wm)
        vol.register()
        at = AssistiveTouchController(this, cfg, wm, vol)
        callScr = CallScreenController(this, cfg, wm)
        panelCtl = PanelController(this, cfg, wm)
        top.panels = panelCtl
        Lang.update(cfg)
        callScr.register()
        islandTouch = IslandTouchController(this, wm)
        islandReply = IslandReplyController(this, wm)
        islandReply.onSend = { a, t ->
            IslandSources.sendReply(this, a, t)
            sv?.isl?.finishReply(a)
        }
        islandReply.onCancel = { sv?.isl?.cancelReply() }
        IslandBus.cfg = cfg
        IslandSources.startVoiceWatch(this)
        refreshHomePkgs()
        registerRcv()
        registerNet()
        registerTel()
        cfg.sp.registerOnSharedPreferenceChangeListener(this)
        applyAll()
        refreshWifi()
        refreshIndicators()
        h.postDelayed(ticker, 1500)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val p = e.packageName?.toString() ?: return
        val cn = e.className?.toString() ?: ""
        if (p == "com.android.systemui" || p == packageName || cn.startsWith("android.widget.")) return
        if (p.contains("inputmethod") || p.contains("keyboard")) return
        curPkg = p
        IslandBus.fgPkg = p
        if (homePkgs.isEmpty()) refreshHomePkgs()
        updateLauncherState()
        h.removeCallbacks(sampleRun)
        h.postDelayed(sampleRun, 350)
    }

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!::vol.isInitialized) return false
        return vol.onKey(event)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        h.postDelayed({ applyAll() }, 200)
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        if (::cfg.isInitialized) runCatching { cfg.sp.unregisterOnSharedPreferenceChangeListener(this) }
        runCatching { rcv?.let { unregisterReceiver(it) } }
        runCatching { netCb?.let { cm?.unregisterNetworkCallback(it) } }
        runCatching { vpnCb?.let { cm?.unregisterNetworkCallback(it) } }
        unregisterTel()
        IslandSources.stopVoiceWatch(this)
        IslandBus.engine = null
        if (::islandTouch.isInitialized) islandTouch.remove()
        if (::islandReply.isInitialized) islandReply.hide()
        sv?.let { runCatching { wm.removeView(it) } }
        if (::nav.isInitialized) nav.remove()
        if (::top.isInitialized) top.remove()
        if (::edge.isInitialized) edge.remove()
        if (::at.isInitialized) at.remove()
        if (::callScr.isInitialized) callScr.destroy()
        if (::panelCtl.isInitialized) panelCtl.remove()
        if (::vol.isInitialized) vol.destroy()
        sv = null
        if (::cfg.isInitialized) restoreStock()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ prefs

    private val applyRun = Runnable { applyAll() }

    override fun onSharedPreferenceChanged(sp: SharedPreferences, key: String?) {
        if (key == "lang") Lang.update(cfg)
        if (key == "permTick") { unregisterTel(); registerTel() }
        if (key == "testTick") { h.post { sv?.playCharge(batPct) }; return }
        if (key == "demoCall") { h.post { if (::callScr.isInitialized) callScr.demo() }; return }
        if (key == "demoVolume") { h.post { if (::vol.isInitialized) vol.demo() }; return }
        if (key == "demoIsland") {
            val t = cfg.sp.getString("demoIsland", "")?.substringBefore(':').orEmpty()
            val type = IslandType.values().firstOrNull { it.key == t }
            if (type != null) h.post {
                val v = sv ?: return@post
                if (type == IslandType.CHARGE) v.playCharge(batPct) else IslandSources.demo(this, v.isl, type)
            }
            return
        }
        if (key != null && key.startsWith("isl_")) {
            h.post {
                val e = sv?.isl ?: return@post
                e.acts.map { it.type }.filter { !IslandBus.on(it) }.forEach { e.end(it) }
                IslandSources.resync(this)
            }
            return
        }
        h.removeCallbacks(applyRun)
        h.postDelayed(applyRun, 80)
    }

    // ------------------------------------------------------------------ build windows

    private fun applyAll() {
        if (!::cfg.isInitialized) return
        ensureStatus()
        nav.ensure()
        top.ensure(cfg.topGesture && cfg.status && sv != null && !(land && cfg.hideLandscape), statusPx)
        edge.ensure(edgeEnabled())
        if (::at.isInitialized) at.ensure()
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
            IslandBus.engine = null
            if (::islandTouch.isInitialized) islandTouch.remove()
            return
        }
        val sys = sysDim("status_bar_height", dpi(24))
        val sh = if (land) minOf(sys, dpi(28)) else sys
        statusPx = sh
        val glass = cfg.bgMode == 2 && Build.VERSION.SDK_INT >= 31 && wm.isCrossWindowBlurEnabled
        val wh = if (cfg.island && !land && !glass) maxOf(sh, dpi(cfg.islandTop + cfg.islandH + 10)) else sh
        baseWh = wh
        glassMode = glass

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
            v.isl.onNeedH = { resizeStatus() }
            v.isl.onTouchRect = { r -> islandTouch.update(r) }
            islandTouch.engine = v.isl
            v.isl.onReplyOpen = { a, r -> islandReply.show(a, r) }
            v.isl.onReplyClose = { islandReply.hide() }
            IslandBus.engine = v.isl
            h.post { IslandSources.resync(this) }
        }
        val needH = sv?.isl?.needH ?: 0
        lp.height = maxOf(wh, needH)
        if (glass && lp.height == wh) {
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

    /** jendela status bar membesar saat island melebar ke bawah (expanded) lalu kembali ke tinggi normal */
    private fun resizeStatus() {
        val lp = slp ?: return
        val v = sv ?: return
        val newH = maxOf(baseWh, v.isl.needH)
        if (lp.height == newH) return
        lp.height = newH
        if (glassMode && newH == baseWh) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            if (Build.VERSION.SDK_INT >= 31) lp.blurBehindRadius = 28
        } else {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            if (Build.VERSION.SDK_INT >= 31) lp.blurBehindRadius = 0
        }
        runCatching { wm.updateViewLayout(v, lp) }
    }

    private fun edgeEnabled(): Boolean = when (cfg.edgeBack) {
        1 -> true
        2 -> false
        else -> runCatching { Settings.Secure.getInt(contentResolver, "navigation_mode", 2) }.getOrDefault(2) != 2
    }

    private fun refreshHomePkgs() {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val set = HashSet<String>()
        runCatching { packageManager.queryIntentActivities(i, PackageManager.MATCH_ALL).forEach { set.add(it.activityInfo.packageName) } }
        runCatching { packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.let { set.add(it) } }
        homePkgs = set
    }

    private fun isLauncher(p: String): Boolean {
        if (p in homePkgs) return true
        return p.contains("launcher", ignoreCase = true)
    }

    private fun updateLauncherState() {
        nav.setOnLauncher(isLauncher(curPkg))
    }

    private fun pushAll() {
        sv?.let {
            it.applyCfg(cfg)
            it.timeText = timeStr()
            it.signal = sigLvl
            it.netType = netT
            it.wifi = wifiLevel()
            it.battery = batPct
            it.charging = chg
            it.powerSave = psave
            it.landscape = land
            it.signal2 = sig2Lvl
            it.invalidate()
        }
        pushIndicators()
    }

    // ------------------------------------------------------------------ warna otomatis

    private fun iconFor(bg: Int) = when (cfg.iconMode) {
        1 -> Color.WHITE
        2 -> Color.BLACK
        else -> if (lum(bg) < 0.5f) Color.WHITE else Color.BLACK
    }

    private fun applyColors(animate: Boolean) {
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
        nav.setColors(nIcon, nBg, animate)
        val s = sv ?: return
        colorAnim?.cancel()
        val sI0 = s.iconColor
        val sB0 = s.bgColor
        if (!animate) {
            s.iconColor = sIcon; s.bgColor = sBg; s.invalidate()
            return
        }
        val ev = ArgbEvaluator()
        colorAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                s.iconColor = ev.evaluate(f, sI0, sIcon) as Int
                s.bgColor = ev.evaluate(f, sB0, sBg) as Int
                s.invalidate()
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
            if (!Guard.ok(this@IosSystemService)) {
                nav.remove(); top.remove(); edge.remove(); vol.remove(); at.remove(); callScr.remove(); panelCtl.remove()
                sv?.let { runCatching { wm.removeView(it) } }; sv = null
                disableSelf(); return
            }
            if (screenOn) { sample(); refreshIndicators(); refreshWifi() }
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

    private fun avg(b: Bitmap, y0: Int, y1: Int, xa: Int = 0, xb: Int = b.width): Int {
        val hh = b.height
        val ya = y0.coerceIn(0, hh - 1)
        val yb = y1.coerceIn(ya, hh - 1)
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        val stepX = maxOf(1, (xb - xa) / 24)
        var x = xa + stepX / 2
        while (x < xb && x < b.width) {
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
        val nh = nav.heightPx
        val cxm = b.width / 2
        val bot = avg(b, b.height - nh - dpi(10), b.height - nh - dpi(2), cxm - nav.widthPx / 2, cxm + nav.widthPx / 2)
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
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction("android.location.MODE_CHANGED")
            addAction("android.bluetooth.adapter.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.device.action.ACL_CONNECTED")
            addAction("android.bluetooth.device.action.ACL_DISCONNECTED")
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_ON -> { screenOn = true; IslandBus.screenOn = true; sample() }
                    Intent.ACTION_SCREEN_OFF -> { screenOn = false; IslandBus.screenOn = false }
                    AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                        IslandSources.ringer((getSystemService(AUDIO_SERVICE) as AudioManager).ringerMode)
                        refreshWifi(); refreshIndicators()
                    }
                    "android.bluetooth.device.action.ACL_CONNECTED" -> {
                        val dev = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE, android.bluetooth.BluetoothDevice::class.java)
                        else @Suppress("DEPRECATION") i.getParcelableExtra<android.bluetooth.BluetoothDevice>(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
                        IslandSources.headset(this@IosSystemService, dev)
                        refreshWifi(); refreshIndicators()
                    }
                    Intent.ACTION_BATTERY_CHANGED -> battery(i)
                    WifiManager.RSSI_CHANGED_ACTION -> {
                        wifiRssi = i.getIntExtra(WifiManager.EXTRA_NEW_RSSI, wifiRssi)
                        pushWifi()
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        psave = (getSystemService(POWER_SERVICE) as PowerManager).isPowerSaveMode
                        sv?.let { it.powerSave = psave; it.invalidate() }
                    }
                    Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                        sv?.let { it.timeText = timeStr() }
                    else -> { refreshWifi(); refreshIndicators() }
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
        if (cfg.chargeAnim) {
            if (plugged && !lastPlugged) sv?.playCharge(batPct)
            else if (!plugged && batPct <= 20 && lastPct > 20) sv?.playCharge(batPct)
        }
        lastPlugged = plugged
        lastPct = batPct
    }

    private fun pushWifi() {
        sv?.let { it.wifi = wifiLevel(); it.invalidate() }
    }

    private fun pushNet() {
        sv?.let { it.signal = sigLvl; it.signal2 = sig2Lvl; it.netType = netT; it.invalidate() }
    }

    private fun refreshWifi() {
        val wmg = applicationContext.getSystemService(WifiManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val info = runCatching { wmg.connectionInfo }.getOrNull()
        val on = runCatching { wmg.isWifiEnabled }.getOrDefault(false)
        val conn = on && info != null && info.supplicantState == SupplicantState.COMPLETED
        if (conn && info != null && info.rssi > -127) wifiRssi = info.rssi
        val act = runCatching {
            val n = cm?.activeNetwork
            n != null && cm?.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }.getOrDefault(false)
        wifiConnected = conn || act || (on && cbWifi)
        pushWifi()
    }

    private fun registerNet() {
        val c = getSystemService(ConnectivityManager::class.java) ?: return
        cm = c
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                cbWifi = true
                if (Build.VERSION.SDK_INT >= 29) {
                    val s = caps.signalStrength
                    if (s != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) wifiRssi = s
                }
                refreshWifi()
            }

            override fun onLost(n: Network) {
                cbWifi = false
                refreshWifi()
            }
        }
        netCb = cb
        runCatching { c.registerNetworkCallback(req, cb, h) }

        val vreq = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val vcb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { vpnS = true; pushIndicators() }
            override fun onLost(n: Network) { vpnS = false; pushIndicators() }
        }
        vpnCb = vcb
        runCatching { c.registerNetworkCallback(vreq, vcb, h) }
    }

    @Suppress("DEPRECATION")
    private fun refreshIndicators() {
        val am = getSystemService(AudioManager::class.java)
        air = runCatching { Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }.getOrDefault(false)
        silentS = am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL
        dndS = runCatching {
            val f = getSystemService(NotificationManager::class.java).currentInterruptionFilter
            f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }.getOrDefault(false)
        locS = runCatching { getSystemService(LocationManager::class.java).isLocationEnabled }.getOrDefault(false)
        btS = am != null && runCatching { am.isBluetoothA2dpOn || am.isBluetoothScoOn }.getOrDefault(false)
        pushIndicators()
    }

    private fun pushIndicators() {
        sv?.let {
            it.airplane = air && cfg.icAirplane
            it.silent = silentS && cfg.icSilent
            it.dnd = dndS && cfg.icDnd
            it.loc = locS && cfg.icLoc
            it.bt = btS && cfg.icBt
            it.vpn = vpnS && cfg.icVpn
            it.invalidate()
        }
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
        val base = getSystemService(TelephonyManager::class.java) ?: return
        val subs = runCatching {
            getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList
        }.getOrNull()?.sortedBy { it.simSlotIndex }.orEmpty()
        dataSub = runCatching { SubscriptionManager.getDefaultDataSubscriptionId() }.getOrDefault(-1)
        if (subs.isEmpty()) {
            sigLvl = -1; sig2Lvl = -2; netT = ""
            pushNet(); return
        }
        sigLvl = 0
        sig2Lvl = if (subs.size >= 2) -1 else -2
        subs.take(2).forEachIndexed { idx, s ->
            val t = runCatching { base.createForSubscriptionId(s.subscriptionId) }.getOrDefault(base)
            val isData = subs.size == 1 || s.subscriptionId == dataSub
            runCatching { reg(t, idx, isData) }
        }
    }

    @Suppress("DEPRECATION")
    private fun reg(t: TelephonyManager, slot: Int, isData: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) {
            val cb = TelCb(slot, isData)
            t.registerTelephonyCallback(mainExecutor, cb)
            telRegs.add(Pair(t, cb))
        } else {
            val l = object : PhoneStateListener() {
                override fun onSignalStrengthsChanged(s: SignalStrength) { setSig(slot, s.level) }
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) { IslandSources.phoneState(this@IosSystemService, state) }
                override fun onDataConnectionStateChanged(state: Int, networkType: Int) {
                    if (isData) { baseType = if (state == TelephonyManager.DATA_CONNECTED) networkType else 0; netT = label(); pushNet() }
                }
            }
            t.listen(l, PhoneStateListener.LISTEN_SIGNAL_STRENGTHS or PhoneStateListener.LISTEN_DATA_CONNECTION_STATE or PhoneStateListener.LISTEN_CALL_STATE)
            telRegs.add(Pair(t, l))
        }
    }

    private fun setSig(slot: Int, level: Int) {
        if (slot == 0) sigLvl = level else sig2Lvl = level
        pushNet()
    }

    @Suppress("DEPRECATION")
    private fun unregisterTel() {
        for ((t, cb) in telRegs) runCatching {
            if (Build.VERSION.SDK_INT >= 31) t.unregisterTelephonyCallback(cb as TelephonyCallback)
            else t.listen(cb as PhoneStateListener, PhoneStateListener.LISTEN_NONE)
        }
        telRegs.clear()
    }

    @TargetApi(31)
    private inner class TelCb(val slot: Int, val isData: Boolean) : TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener,
        TelephonyCallback.DataConnectionStateListener,
        TelephonyCallback.DisplayInfoListener,
        TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            IslandSources.phoneState(this@IosSystemService, state)
        }

        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
            setSig(slot, signalStrength.level)
        }

        override fun onDataConnectionStateChanged(state: Int, networkType: Int) {
            if (!isData) return
            baseType = if (state == TelephonyManager.DATA_CONNECTED) networkType else 0
            netT = label(); pushNet()
        }

        override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
            if (!isData) return
            overrideType = telephonyDisplayInfo.overrideNetworkType
            netT = label(); pushNet()
        }
    }

    // ------------------------------------------------------------------ ikon bawaan (opsional)

    private fun stockIcons() {
        if (cfg.hideStock) {
            runCatching {
                Settings.Secure.putString(
                    contentResolver, "icon_blacklist",
                    "volume,zen,bluetooth,wifi,mobile,airplane,battery,clock,alarm_clock,managed_profile,vpn,location,hotspot,cast,headset,nfc,rotate,sync_failing,ethernet,volte,vowifi"
                )
                cfg.put("stockSet", true)
            }
            // pill gesture bawaan (One UI / beberapa ROM)
            runCatching { Settings.Global.putInt(contentResolver, "navigation_bar_gesture_hint", 0) }
            runCatching { Settings.Secure.putInt(contentResolver, "navigation_bar_gesture_hint", 0) }
        } else restoreStock()
    }

    private fun restoreStock() {
        if (!cfg.b("stockSet", false)) return
        runCatching {
            Settings.Secure.putString(contentResolver, "icon_blacklist", null)
            cfg.put("stockSet", false)
        }
        runCatching { Settings.Global.putInt(contentResolver, "navigation_bar_gesture_hint", 1) }
        runCatching { Settings.Secure.putInt(contentResolver, "navigation_bar_gesture_hint", 1) }
    }
}
