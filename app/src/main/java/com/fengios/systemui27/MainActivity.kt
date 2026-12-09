package com.fengios.systemui27

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Process
import android.os.Looper
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var cfg: Cfg
    private lateinit var pal: Pal
    private lateinit var kit: IosKit
    private lateinit var root: FrameLayout
    private val h = Handler(Looper.getMainLooper())

    private var greetRun: Runnable? = null
    private var setupStatus: TextView? = null
    private var accRight: LinearLayout? = null
    private var permRight: LinearLayout? = null
    private var notifRight: LinearLayout? = null
    private var advRight: LinearLayout? = null
    private var profileSub: TextView? = null
    private var pvStatus: StatusBarView? = null
    private var pvHome: HomeBarView? = null
    private var pvVolume: VolumeHudView? = null
    private var pvMode = 0
    private var inSetupStep = -1
    private val stack = ArrayList<View>()

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshPreview() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val blue get() = Color.parseColor("#0A84FF")
    private fun c(hex: String) = Color.parseColor(hex)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        cfg = Cfg(this)
        Lang.update(cfg)
        pal = Pal(this)
        kit = IosKit(this, pal)
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.bg
        var f = 0
        if (!pal.dark) f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = f
        root = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        setContentView(root)
        if (!Guard.ok(this, true)) { showTamper(); return }
        if (!cfg.b("setupDone", false)) showSetup(0, true) else showSettings()
    }

    override fun onResume() {
        super.onResume()
        if (!tampered && !Guard.ok(this)) { showTamper(); return }
        cfg.sp.registerOnSharedPreferenceChangeListener(prefListener)
        refreshState()
    }

    override fun onPause() {
        cfg.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        super.onPause()
    }

    override fun onDestroy() {
        stopGreet()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (stack.size > 1) pop() else super.onBackPressed()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) {
            cfg.sp.edit().putLong("permTick", System.currentTimeMillis()).apply()
        }
        refreshState()
        if (inSetupStep == 2) showSetup(3, true)
    }

    private fun accOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(IosSystemService::class.java.name)
    }

    private fun permOn() = checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
    private fun notifOn() = (Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)
    private fun advOn() = checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    private fun refreshState() {
        val on = accOn()
        setupStatus?.let {
            it.text = Lang.tr(if (on) "Layanan aktif" else "Layanan belum aktif")
            it.setTextColor(if (on) pal.green else c("#FF9F0A"))
        }
        (accRight?.getChildAt(0) as? TextView)?.text = Lang.tr(if (on) "Aktif" else "Mati")
        (permRight?.getChildAt(0) as? TextView)?.text = Lang.tr(if (permOn()) "Diizinkan" else "Belum")
        (advRight?.getChildAt(0) as? TextView)?.text = Lang.tr(if (advOn()) "Diizinkan" else "Belum")
        (notifRight?.getChildAt(0) as? TextView)?.text = Lang.tr(if (notifOn()) "Aktif" else "Belum")
        profileSub?.text = Lang.tr(if (on) "Layanan aktif" else "Layanan belum aktif")
    }

    // ==================================================================== ANTI-MODIFIKASI

    private var tampered = false

    /** Popup ala iOS; aplikasi tidak bisa dipakai sama sekali. */
    private fun showTamper() {
        tampered = true
        stopGreet()
        root.removeAllViews(); stack.clear()
        root.setBackgroundColor(Color.BLACK)
        root.addView(View(this).apply { setBackgroundColor(Color.parseColor("#66000000")) }, FrameLayout.LayoutParams(-1, -1))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(if (pal.dark) Color.parseColor("#F22C2C2E") else Color.parseColor("#F2F2F2F7"))
                cornerRadius = dp(28).toFloat()
            }
            elevation = dp(24).toFloat()
        }
        box.addView(kit.tv(getString(R.string.tamper_title), 17f, pal.label, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(20), dp(22), dp(20), dp(4))
        })
        box.addView(kit.tv(getString(R.string.tamper_msg), 13f, pal.label).apply {
            gravity = Gravity.CENTER; setPadding(dp(20), dp(4), dp(20), dp(22)); setLineSpacing(0f, 1.1f)
        })
        box.addView(View(this).apply { setBackgroundColor(if (pal.dark) Color.parseColor("#55545458") else Color.parseColor("#4D3C3C43")) },
            LinearLayout.LayoutParams(-1, 1))
        box.addView(kit.tv(getString(R.string.tamper_ok), 17f, pal.blue, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { finishAffinity(); Process.killProcess(Process.myPid()) }
        }, LinearLayout.LayoutParams(-1, dp(50)))
        root.addView(box, FrameLayout.LayoutParams(dp(282), -2, Gravity.CENTER))
        box.alpha = 0f; box.scaleX = 1.12f; box.scaleY = 1.12f
        box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start()
    }

    // ==================================================================== SETUP (ala Setup Assistant iOS)

    private val greets = listOf(
        "Halo", "Hello", "你好", "こんにちは", "Hola", "Bonjour", "안녕하세요", "Привет", "Ciao", "नमस्ते"
    )

    private fun stopGreet() {
        greetRun?.let { h.removeCallbacks(it) }
        greetRun = null
    }

    private fun capsule(text: String, primary: Boolean, click: () -> Unit): TextView =
        TextView(this).apply {
            this.text = Lang.tr(text)
            textSize = 17f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (primary) Color.WHITE else pal.blue)
            if (primary) background = GradientDrawable().apply { setColor(pal.blue); cornerRadius = dp(28).toFloat() }
            setOnClickListener { click() }
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().alpha(0.6f).setDuration(80).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().alpha(1f).setDuration(160).start()
                }
                false
            }
        }

    private fun showSetup(i: Int, forward: Boolean) {
        stopGreet()
        inSetupStep = i
        setupStatus = null
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val top = FrameLayout(this)
        if (i > 0) top.addView(kit.tv("‹  Kembali", 17f, pal.blue).apply {
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener { showSetup(i - 1, false) }
        })
        page.addView(top, LinearLayout.LayoutParams(-1, dp(56)))

        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(32), 0, dp(32), 0) }
        page.addView(mid, LinearLayout.LayoutParams(-1, 0, 1f))

        fun bigTitle(t: String) = kit.tv(t, 32f, pal.label).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD); gravity = Gravity.CENTER
        }
        fun body(t: String) = kit.tv(t, 17f, pal.sec).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) }
        fun hero(kind: Int, color: Int) {
            val box = FrameLayout(this).apply { background = GradientDrawable().apply { setColor(color); cornerRadius = dp(24).toFloat() } }
            box.addView(GlyphView(this, kind), FrameLayout.LayoutParams(dp(96), dp(96)))
            mid.addView(box, LinearLayout.LayoutParams(dp(96), dp(96)).apply { bottomMargin = dp(32) })
        }

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), 0, dp(24), dp(28)) }
        page.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        fun primary(t: String, cb: () -> Unit) = bottom.addView(capsule(t, true, cb), LinearLayout.LayoutParams(-1, dp(56)))
        fun secondary(t: String, cb: () -> Unit) =
            bottom.addView(capsule(t, false, cb), LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(6) })

        when (i) {
            0 -> {
                val g = kit.tv(greets[if (Lang.english) 1 else 0], 60f, pal.label).apply {
                    typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL); gravity = Gravity.CENTER
                }
                mid.addView(g)
                mid.addView(body("iOS 27 System UI").apply { setPadding(0, dp(16), 0, 0) })
                val lr = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(30), 0, 0) }
                for ((v, name) in listOf(1 to "Bahasa Indonesia", 2 to "English")) {
                    val sel = Lang.english == (v == 2)
                    lr.addView(TextView(this).apply {
                        text = name; textSize = 15f; gravity = Gravity.CENTER
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setPadding(dp(18), dp(10), dp(18), dp(10))
                        setTextColor(if (sel) Color.WHITE else pal.blue)
                        background = GradientDrawable().apply {
                            setColor(if (sel) pal.blue else Color.TRANSPARENT); setStroke(dp(1), pal.blue); cornerRadius = dp(20).toFloat()
                        }
                        setOnClickListener { cfg.put("lang", v); Lang.update(cfg); showSetup(0, true) }
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5); marginEnd = dp(5) })
                }
                mid.addView(lr)
                var n = if (Lang.english) 1 else 0
                val r = object : Runnable {
                    override fun run() {
                        g.animate().alpha(0f).setDuration(350).withEndAction {
                            n = (n + 1) % greets.size
                            g.text = greets[n]
                            g.animate().alpha(1f).setDuration(450).start()
                        }.start()
                        h.postDelayed(this, 2300)
                    }
                }
                greetRun = r
                h.postDelayed(r, 2300)
                primary("Lanjutkan") { showSetup(1, true) }
            }
            1 -> {
                hero(4, c("#34C759"))
                mid.addView(bigTitle("Aktifkan Layanan"))
                mid.addView(body("Status bar dan home indicator iOS berjalan lewat layanan Aksesibilitas.").apply { setPadding(0, dp(12), 0, 0) })
                setupStatus = kit.tv("", 15f, pal.sec).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) }
                mid.addView(setupStatus)
                mid.addView(kit.tv(
                    "Android 13+: bila tombolnya abu-abu, buka Info Aplikasi, ketuk titik tiga, lalu pilih “Izinkan setelan terbatas”.",
                    13f, pal.sec
                ).apply { gravity = Gravity.CENTER; setPadding(0, dp(22), 0, 0) })
                primary("Buka Pengaturan Aksesibilitas") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                secondary("Lanjutkan") { showSetup(2, true) }
                refreshState()
            }
            2 -> {
                hero(6, c("#5856D6"))
                mid.addView(bigTitle("Izin Sinyal"))
                mid.addView(body("Dibutuhkan untuk menampilkan kekuatan sinyal, dual SIM dan jenis jaringan (5G/LTE) secara real-time.").apply { setPadding(0, dp(12), 0, 0) })
                primary("Izinkan") { requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 1) }
                secondary("Lewati") { showSetup(3, true) }
            }
            else -> {
                hero(5, c("#FFCC00"))
                mid.addView(bigTitle("Semua Siap"))
                mid.addView(body("Atur ukuran jam, ikon, jarak, Dynamic Island dan home indicator kapan saja di Pengaturan.").apply { setPadding(0, dp(12), 0, 0) })
                primary("Mulai") {
                    cfg.put("setupDone", true)
                    showSettings()
                }
            }
        }

        val old = if (root.childCount > 0) root.getChildAt(0) else null
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        if (old != null) {
            val w = root.width.toFloat().coerceAtLeast(1f)
            val dir = if (forward) 1f else -1f
            page.translationX = w * dir
            page.animate().translationX(0f).setDuration(380).setInterpolator(DecelerateInterpolator(2.2f)).start()
            old.animate().translationX(-w * 0.3f * dir).alpha(0.4f).setDuration(380)
                .setInterpolator(DecelerateInterpolator(2.2f)).withEndAction { root.removeView(old) }.start()
        }
    }

    // ==================================================================== NAVIGASI HALAMAN

    private fun push(v: View) {
        val prev = stack.lastOrNull()
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        stack.add(v)
        if (prev != null) {
            val w = root.width.toFloat().coerceAtLeast(1f)
            v.translationX = w
            v.animate().translationX(0f).setDuration(380).setInterpolator(DecelerateInterpolator(2.2f)).start()
            prev.animate().translationX(-w * 0.28f).alpha(0.55f).setDuration(380)
                .setInterpolator(DecelerateInterpolator(2.2f)).withEndAction { prev.visibility = View.GONE }.start()
        }
    }

    private fun pop() {
        if (stack.size <= 1) return
        val top = stack.removeAt(stack.size - 1)
        val prev = stack.last()
        val w = root.width.toFloat().coerceAtLeast(1f)
        prev.visibility = View.VISIBLE
        prev.translationX = -w * 0.28f
        prev.alpha = 0.55f
        prev.animate().translationX(0f).alpha(1f).setDuration(340).setInterpolator(DecelerateInterpolator(2.2f)).start()
        top.animate().translationX(w).setDuration(340).setInterpolator(DecelerateInterpolator(2.2f))
            .withEndAction {
                root.removeView(top)
                if (stack.size == 1) rebuildMain()
            }.start()
    }

    private fun rebuildMain() {
        val old = stack[0]
        val idx = root.indexOfChild(old)
        val nv = mainPage()
        root.removeView(old)
        root.addView(nv, idx, FrameLayout.LayoutParams(-1, -1))
        stack[0] = nv
        refreshState()
    }

    /** Kerangka halaman: judul besar, top bar kecil yang muncul saat scroll, tombol kembali. */
    private fun page(title: String, parent: String?, fill: (LinearLayout) -> Unit): FrameLayout {
        val frame = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(44), 0, dp(56)) }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(col) }
        frame.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val bar = FrameLayout(this)
        val small = kit.tv(title, 17f, pal.label, true).apply { alpha = 0f; gravity = Gravity.CENTER }
        bar.addView(small, FrameLayout.LayoutParams(-2, -1).apply { gravity = Gravity.CENTER })
        val hair = View(this).apply { setBackgroundColor(pal.sep); alpha = 0f }
        bar.addView(hair, FrameLayout.LayoutParams(-1, 1).apply { gravity = Gravity.BOTTOM })
        if (parent != null) {
            bar.addView(kit.tv("‹  ${Lang.tr(parent)}", 17f, pal.blue).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), 0, dp(24), 0)
                setOnClickListener { pop() }
            }, FrameLayout.LayoutParams(-2, -1).apply { gravity = Gravity.START })
        }
        frame.addView(bar, FrameLayout.LayoutParams(-1, dp(44)))
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            val f = ((y - dp(34)) / dp(24).toFloat()).coerceIn(0f, 1f)
            small.alpha = f; hair.alpha = f
            bar.setBackgroundColor(Color.argb((235 * f).toInt(), Color.red(pal.bg), Color.green(pal.bg), Color.blue(pal.bg)))
        }
        col.addView(kit.tv(title, 34f, pal.label).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(dp(32), dp(6), dp(16), dp(10))
        })
        fill(col)
        return frame
    }

    // ==================================================================== PRATINJAU

    private fun applyPreviewState(sv: StatusBarView) {
        sv.applyCfg(cfg)
        sv.battery = 87; sv.signal = 4; sv.timeText = "9:41"; sv.iconColor = Color.WHITE
        if (pvMode == 1) {
            sv.wifi = 0; sv.netType = "5G"
            sv.silent = cfg.icSilent; sv.dnd = cfg.icDnd; sv.bt = cfg.icBt; sv.vpn = cfg.icVpn; sv.loc = cfg.icLoc
        } else {
            sv.wifi = 3; sv.netType = ""
            sv.silent = false; sv.dnd = false; sv.bt = false; sv.vpn = false; sv.loc = false
        }
        sv.airplane = false
    }

    private fun refreshPreview() {
        pvStatus?.let { applyPreviewState(it) }
        pvVolume?.let { it.showLabel = cfg.volLabel; it.clear = cfg.volClear; it.invalidate() }
        pvHome?.let {
            it.thick = cfg.lineThick.toFloat(); it.lineW = cfg.lineW.toFloat()
            (it.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.width = dp(cfg.lineW + 44); it.layoutParams = lp
            }
        }
    }

    /** mode 0 = status bar biasa, 1 = semua ikon aktif; bottom = tampilan bawah (dock + home indicator) */
    private fun previewFrame(col: LinearLayout, mode: Int, bottom: Boolean = false) {
        pvMode = mode
        val pp = PhonePreview(this, pal, bottom, cfg)
        pvStatus = pp.status
        pvHome = pp.home
        pp.status?.let { applyPreviewState(it) }
        col.addView(pp, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(2), dp(16), dp(6)) })
    }

    // ==================================================================== HALAMAN UTAMA

    private fun onOff(b: Boolean) = if (b) "Aktif" else "Mati"

    private fun mainPage(): View = page("System UI", null) { col ->
        val g0 = kit.group(col)
        val prof = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)) }
        prof.addView(ImageView(this).apply { setImageResource(R.drawable.ic_app_icon) },
            LinearLayout.LayoutParams(dp(60), dp(60)).apply { rightMargin = dp(16) })
        val pc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pc.addView(kit.tv("iOS 27 System UI", 20f, pal.label, true))
        profileSub = kit.tv("", 14f, pal.sec).apply { setPadding(0, dp(4), 0, 0) }
        pc.addView(profileSub)
        prof.addView(pc, LinearLayout.LayoutParams(0, -2, 1f))
        g0.addView(prof)

        previewFrame(col, 0)

        kit.header(col, "Layanan")
        val g1 = kit.group(col)
        kit.row(g1, 4, c("#34C759"), "Layanan & Izin", kit.valueChevron(""), { push(pageService()) })

        kit.header(col, "Status Bar")
        val g2 = kit.group(col)
        kit.row(g2, 0, c("#0A84FF"), "Tampilan", kit.valueChevron(onOff(cfg.status)), { push(pageStatus()) })
        kit.row(g2, 6, c("#FF3B30"), "Ikon Status", kit.valueChevron(""), { push(pageIcons()) })
        kit.row(g2, 3, c("#FF9500"), "Ukuran & Jarak", kit.valueChevron(""), { push(pageSize()) })
        kit.row(g2, 1, c("#3A3A3C"), "Dynamic Island", kit.valueChevron(onOff(cfg.island)), { push(pageIsland()) })
        kit.row(g2, 5, c("#AF52DE"), "Animasi", kit.valueChevron(onOff(cfg.anim)), { push(pageAnim()) })

        kit.header(col, "Navigation Bar")
        val g3 = kit.group(col)
        kit.row(g3, 2, c("#8E8E93"), "Home Indicator", kit.valueChevron(onOff(cfg.nav)), { push(pageHome()) })
        kit.row(g3, 14, c("#30B0C7"), "Gesture", kit.valueChevron(""), { push(pageGesture()) })

        kit.header(col, "Volume")
        val gv = kit.group(col)
        kit.row(gv, 16, c("#FF2D55"), "Volume iOS 27", kit.valueChevron(onOff(cfg.volume)), { push(pageVolume()) })

        kit.header(col, "AssistiveTouch")
        val ga = kit.group(col)
        kit.row(ga, 17, c("#636366"), "AssistiveTouch", kit.valueChevron(onOff(cfg.atouch)), { push(pageAssistive()) })

        kit.header(col, "Pusat Notifikasi & Kontrol")
        val gpn = kit.group(col)
        kit.row(gpn, 4, c("#5E5CE6"), "Panel iOS 27", kit.valueChevron(onOff(cfg.panels)), { push(pagePanels()) })

        kit.header(col, "Panggilan")
        val gcl = kit.group(col)
        kit.row(gcl, 4, c("#34C759"), "Layar Panggilan", kit.valueChevron(onOff(cfg.callFull)), { push(pageCall()) })

        kit.header(col, "Lainnya")
        val g4 = kit.group(col)
        kit.row(g4, -1, 0, "Bahasa / Language", kit.valueChevron(when (cfg.i("lang", 0)) { 1 -> "Bahasa Indonesia"; 2 -> "English"; else -> "Auto" }), {
            cfg.put("lang", (cfg.i("lang", 0) + 1) % 3)
            Lang.update(cfg)
            recreate()
        })
        kit.row(g4, 7, c("#8E8E93"), "Lanjutan", kit.valueChevron(""), { push(pageAdvanced()) })
        // opsi paling bawah
        val gc = kit.group(col)
        (gc.layoutParams as LinearLayout.LayoutParams).topMargin = dp(28)
        gc.addView(kit.tv(getString(R.string.credit), 13f, pal.sec).apply {
            gravity = Gravity.CENTER; setPadding(dp(16), dp(15), dp(16), dp(15))
        }, LinearLayout.LayoutParams(-1, -2))
        refreshState()
    }

    private fun showSettings() {
        stopGreet()
        inSetupStep = -1
        root.removeAllViews()
        stack.clear()
        push(mainPage())
    }

    // ==================================================================== KATEGORI

    private fun pageService(): View = page("Layanan & Izin", "System UI") { col ->
        val g1 = kit.group(col)
        accRight = kit.valueChevron("")
        kit.row(g1, 4, c("#34C759"), "Layanan Aksesibilitas", accRight, { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        permRight = kit.valueChevron("")
        kit.row(g1, 6, c("#5856D6"), "Izin Status Telepon", permRight, {
            requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 1)
        })
        kit.footer(col, "Layanan Aksesibilitas menampilkan status bar dan home indicator di atas aplikasi lain. Izin telepon dipakai untuk sinyal, dual SIM dan jenis jaringan (5G/LTE).")
        kit.header(col, "Izin lanjutan")
        val g2 = kit.group(col)
        advRight = kit.valueChevron("")
        kit.row(g2, 7, c("#8E8E93"), "Setelan Sistem (adb)", advRight, null)
        kit.footer(col, "Opsional, hanya untuk menyembunyikan ikon status bar bawaan dan pill gesture bawaan. Sekali lewat adb/Termux:\npm grant $packageName android.permission.WRITE_SECURE_SETTINGS")
            .setTextIsSelectable(true)
        kit.header(col, "Setup")
        val g3 = kit.group(col)
        kit.row(g3, -1, 0, "Ulangi Setup", kit.valueChevron(""), {
            cfg.put("setupDone", false)
            root.removeAllViews(); stack.clear()
            showSetup(0, true)
        })
        refreshState()
    }

    private fun pageStatus(): View = page("Tampilan", "System UI") { col ->
        previewFrame(col, 0)
        kit.header(col, "Status bar")
        val g = kit.group(col)
        kit.switchRow(g, 0, c("#0A84FF"), "Status bar iOS", cfg.status) { cfg.put("status", it) }
        kit.switchRow(g, 7, c("#8E8E93"), "Angka di dalam baterai", cfg.percentInside) { cfg.put("pctIn", it) }
        kit.switchRow(g, 7, c("#8E8E93"), "Sembunyikan saat landscape", cfg.hideLandscape) { cfg.put("hideLand", it) }
        kit.footer(col, "Mengganti status bar Android dengan status bar iOS: jam, sinyal, Wi-Fi dan baterai.")
        kit.header(col, "Warna")
        val g2 = kit.group(col)
        kit.segRow(g2, "Latar", listOf("Transparan", "Otomatis", "Glass"), cfg.bgMode) { cfg.put("bgMode", it) }
        kit.segRow(g2, "Warna ikon", listOf("Otomatis", "Putih", "Hitam"), cfg.iconMode) { cfg.put("iconMode", it) }
        kit.footer(col, "Otomatis: latar mengikuti warna aplikasi dan menutup ikon status bar bawaan Android. Warna ikon otomatis terang/gelap mengikuti latar.")
    }

    private fun pageIcons(): View = page("Ikon Status", "System UI") { col ->
        previewFrame(col, 1)
        kit.header(col, "Jaringan")
        val g0 = kit.group(col)
        kit.switchRow(g0, 6, c("#34C759"), "Jenis jaringan (5G/LTE)", cfg.showNet) { cfg.put("showNet", it) }
        kit.footer(col, "Sinyal, dual SIM, Wi-Fi dan baterai selalu tampil. Teks 5G/LTE tampil saat Wi-Fi tidak tersambung.")
        kit.header(col, "Muncul saat aktif")
        val g = kit.group(col)
        kit.switchRow(g, 8, c("#FF9500"), "Mode pesawat", cfg.icAirplane) { cfg.put("icAirplane", it) }
        kit.switchRow(g, 15, c("#FF3B30"), "Senyap", cfg.icSilent) { cfg.put("icSilent", it) }
        kit.switchRow(g, 10, c("#5856D6"), "Fokus / Jangan Ganggu", cfg.icDnd) { cfg.put("icDnd", it) }
        kit.switchRow(g, 11, c("#0A84FF"), "Bluetooth (audio)", cfg.icBt) { cfg.put("icBt", it) }
        kit.switchRow(g, 12, c("#007AFF"), "Lokasi", cfg.icLoc) { cfg.put("icLoc", it) }
        kit.switchRow(g, 13, c("#3A3A3C"), "VPN", cfg.icVpn) { cfg.put("icVpn", it) }
        kit.footer(col, "Ikon-ikon ini hanya muncul ketika fiturnya menyala di HP. Pratinjau menampilkan semuanya sekaligus.")
    }

    private fun pageSize(): View = page("Ukuran & Jarak", "System UI") { col ->
        previewFrame(col, 1)
        kit.header(col, "Jam")
        val g1 = kit.group(col)
        kit.switchRow(g1, 7, c("#8E8E93"), "Tampilkan jam", cfg.showTime) { cfg.put("showTime", it) }
        kit.sliderRow(g1, "Ukuran jam", 12, 26, cfg.timeSize, " pt") { cfg.put("timeSize", it) }
        kit.sliderRow(g1, "Geser kiri / kanan", -40, 60, cfg.timeDx, "") { cfg.put("timeDx", it) }
        kit.header(col, "Ikon")
        val g2 = kit.group(col)
        kit.sliderRow(g2, "Ukuran ikon", 60, 160, cfg.iconScale, "%") { cfg.put("iconScale", it) }
        kit.sliderRow(g2, "Jarak antar ikon", 0, 24, cfg.iconGap, "") { cfg.put("iconGap", it) }
        kit.sliderRow(g2, "Geser kiri / kanan", -60, 40, cfg.iconsDx, "") { cfg.put("iconsDx", it) }
        kit.header(col, "Baterai")
        val g3 = kit.group(col)
        kit.sliderRow(g3, "Ukuran angka di baterai", 60, 140, cfg.batSize, "%") { cfg.put("batSize", it) }
        kit.header(col, "Posisi")
        val g4 = kit.group(col)
        kit.sliderRow(g4, "Naik / turun", -12, 12, cfg.rowDy, "") { cfg.put("rowDy", it) }
        kit.footer(col, "Mengatur jam dan semua ikon di baris status bar. Hasilnya langsung terlihat di pratinjau.")
    }

    private fun pageIsland(): View = page("Dynamic Island", "System UI") { col ->
        previewFrame(col, 0)
        val g = kit.group(col)
        kit.switchRow(g, 1, c("#3A3A3C"), "Dynamic Island", cfg.island) { cfg.put("island", it) }
        kit.row(g, 5, c("#FF9F0A"), "Aktivitas Island", kit.valueChevron(""), { push(pageIslandActs()) })
        kit.header(col, "Bentuk")
        val g2 = kit.group(col)
        kit.sliderRow(g2, "Lebar", 80, 200, cfg.islandW, "") { cfg.put("islandW", it) }
        kit.sliderRow(g2, "Tinggi", 24, 50, cfg.islandH, "") { cfg.put("islandH", it) }
        kit.sliderRow(g2, "Jarak dari atas", 0, 30, cfg.islandTop, "") { cfg.put("islandTop", it) }
        kit.footer(col, "Pil hitam di tengah atas. Sesuaikan agar pas menutup kamera depan HP kamu.")
    }

    private fun pageIslandActs(): View = page("Aktivitas Island", "Dynamic Island") { col ->
        previewFrame(col, 0)
        val g = kit.group(col)
        kit.switchRow(g, 1, c("#3A3A3C"), "Aktivitas Dynamic Island", cfg.b("isl_all", true)) { cfg.put("isl_all", it) }
        kit.footer(col, "Ketuk island untuk membuka (expanded), tahan lama untuk membuka, geser ke atas untuk menutup. Dua aktivitas sekaligus: yang kedua muncul sebagai gelembung kecil di kanan; ketuk gelembung untuk menukar.")

        kit.header(col, "Jenis aktivitas")
        val g2 = kit.group(col)
        for (t in IslandType.values()) {
            kit.switchRow(g2, 5, c("#AF52DE"), t.label, cfg.b("isl_" + t.key, true)) { cfg.put("isl_" + t.key, it) }
        }

        kit.header(col, "Akses data")
        val g3 = kit.group(col)
        notifRight = kit.valueChevron("")
        kit.row(g3, 4, c("#FF3B30"), "Akses Notifikasi", notifRight, {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        kit.row(g3, 6, c("#34C759"), "Izin Jawab Panggilan", kit.valueChevron(""), {
            requestPermissions(arrayOf(Manifest.permission.ANSWER_PHONE_CALLS), 2)
        })
        if (Build.VERSION.SDK_INT >= 31) {
            kit.row(g3, 6, c("#0A84FF"), "Izin Bluetooth (AirPods)", kit.valueChevron(""), {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 3)
            })
        }
        kit.footer(col, "Akses Notifikasi dipakai untuk musik, panggilan, timer, stopwatch, navigasi Maps, rekam layar, unduhan dan pesan. Jika opsi tampak abu-abu di Android 13+, buka Info Aplikasi, titik tiga, lalu Izinkan setelan terbatas. Izin jawab panggilan dipakai tombol terima/tolak. Izin Bluetooth dipakai untuk nama dan baterai headset.")

        kit.header(col, "Coba animasi")
        val g4 = kit.group(col)
        for (t in IslandType.values()) {
            kit.row(g4, 5, c("#FFCC00"), "Putar: " + t.label, null, {
                pvStatus?.let { v -> if (t == IslandType.CHARGE) v.playCharge(87) else IslandSources.demo(this, v.isl, t) }
                cfg.sp.edit().putString("demoIsland", t.key + ":" + System.currentTimeMillis()).apply()
            }, pal.blue)
        }
        refreshState()
    }

    private fun pageAnim(): View = page("Animasi", "System UI") { col ->
        previewFrame(col, 0)
        val g = kit.group(col)
        kit.switchRow(g, 5, c("#AF52DE"), "Animasi status bar", cfg.anim) { cfg.put("anim", it) }
        kit.switchRow(g, 5, c("#AF52DE"), "Animasi pengisian daya", cfg.chargeAnim) { cfg.put("chargeAnim", it) }
        kit.footer(col, "Animasi status bar: ikon muncul/hilang dengan pegas, jam berganti halus, baterai terisi mulus, dan status bar turun saat tampil. Pengisian daya: island melebar saat charger dicolok.")
        kit.header(col, "Coba")
        val g2 = kit.group(col)
        kit.row(g2, 5, c("#FFCC00"), "Putar animasi pengisian daya", null, {
            pvStatus?.playCharge(87)
            cfg.sp.edit().putLong("testTick", System.currentTimeMillis()).apply()
        }, pal.blue)
        kit.row(g2, 0, c("#0A84FF"), "Putar animasi masuk", null, { pvStatus?.replayEnter() }, pal.blue)
    }

    private fun pageHome(): View = page("Home Indicator", "System UI") { col ->
        previewFrame(col, 0, true)
        val g = kit.group(col)
        kit.switchRow(g, 2, c("#8E8E93"), "Home indicator", cfg.nav) { cfg.put("nav", it) }
        kit.header(col, "Garis")
        val g2 = kit.group(col)
        kit.sliderRow(g2, "Ketebalan", 3, 9, cfg.lineThick, "") { cfg.put("lineThick", it) }
        kit.sliderRow(g2, "Panjang", 90, 180, cfg.lineW, "") { cfg.put("lineW", it) }
        kit.header(col, "Perilaku")
        val g3 = kit.group(col)
        kit.switchRow(g3, 2, c("#8E8E93"), "Sembunyikan di layar utama", cfg.hideOnLauncher) { cfg.put("hideLauncher", it) }
        kit.switchRow(g3, 2, c("#8E8E93"), "Sembunyikan pill bawaan Android", cfg.navCover) { cfg.put("navCover", it) }
        kit.footer(col, "Garis hilang di layar utama dan muncul lagi saat disentuh. Pill bawaan Android ditutup dengan tambalan kecil seukuran garis.")
    }


    /** Pratinjau pill volume di atas latar sintetis; kacanya dibuat dengan pembangun yang sama dengan HUD asli. */
    private fun volumePreview(col: LinearLayout) {
        val frame = FrameLayout(this)
        val fw = dp(300)
        val fh = dp(250)
        val dens = resources.displayMetrics.density
        val wall = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
        VolumePreviewArt.draw(Canvas(wall), fw.toFloat(), fh.toFloat(), dens)
        frame.background = android.graphics.drawable.BitmapDrawable(resources, wall)
        frame.clipToOutline = true
        frame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(22).toFloat())
        }
        val v = VolumeHudView(this)
        v.applyCfg(cfg)
        v.setLevel(0.5f, false, true)
        val left = dp(cfg.volX.coerceIn(0, 40) + 10)
        val top = ((fh - v.ph) / 2f).toInt()
        val m = v.glassMargin.toInt()
        val bw = v.boxW.toInt() + 2 * m
        val bh = v.boxH.toInt() + 2 * m
        val crop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val cc = Canvas(crop)
        cc.translate(-(left - m).toFloat(), -(top - m).toFloat())
        VolumePreviewArt.draw(cc, fw.toFloat(), fh.toFloat(), dens)
        v.setBackdrop(crop)
        v.showStatic()
        frame.addView(v, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = (left - v.pad).toInt()
            topMargin = (top - v.pad - v.labelH).toInt()
        })
        pvVolume = v
        val wrap = LinearLayout(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(8), 0, dp(4)) }
        wrap.addView(frame, LinearLayout.LayoutParams(fw, fh))
        col.addView(wrap, LinearLayout.LayoutParams(-1, -2))
    }



    private fun pagePanels(): View = page("Panel iOS 27", "System UI") { col ->
        val g = kit.group(col)
        kit.switchRow(g, 4, c("#5E5CE6"), "Pakai panel iOS 27", cfg.panels) { cfg.put("panels", it) }
        kit.footer(col, "Tarik turun dari kiri atau tengah status bar untuk Pusat Notifikasi, dari kanan untuk Pusat Kontrol. Latar layar membesar, memburam, dan menggelap mengikuti tarikan. Usap ke atas atau tekan Kembali untuk menutup.")
        kit.footer(col, "Notifikasi: ketuk tumpukan untuk membuka, usap kartu ke kiri untuk Hide / Clear, ketuk “tersembunyi” untuk menampilkan lagi. Kontrol: kecerahan butuh izin “Ubah pengaturan sistem”; Wi-Fi, Bluetooth, mode pesawat dan sejenisnya membuka panel pengaturan Android karena aplikasi tidak boleh mengubahnya langsung.")
    }

    private fun pageAssistive(): View = page("AssistiveTouch", "System UI") { col ->
        val g = kit.group(col)
        kit.switchRow(g, 17, c("#636366"), "AssistiveTouch", cfg.atouch) { cfg.put("atouch", it) }
        kit.footer(col, "Tombol melayang yang bisa digeser dan menempel ke tepi layar. Ketuk untuk membuka menu: Notification Centre, Home, Control Centre, Siri, Device (kunci layar, rotasi, volume, bisukan), dan More (App Switcher, Screenshot, SOS, Restart).")
        kit.header(col, "Tampilan")
        val g2 = kit.group(col)
        kit.sliderRow(g2, "Opasitas saat diam", 20, 100, cfg.atIdle, "%") { cfg.put("atIdle", it) }
        kit.footer(col, "Rotate Screen mengubah putar otomatis dan butuh izin \"Ubah pengaturan sistem\" untuk app ini (akan dibuka otomatis saat pertama dipakai). Tombol Siri membuka asisten suara bawaan perangkat; SOS membuka pemanggil ke 112.")
    }


    private fun pageCall(): View = page("Layar Panggilan", "System UI") { col ->
        val g = kit.group(col)
        kit.switchRow(g, 4, c("#34C759"), "Layar panggilan penuh", cfg.callFull) { cfg.put("callFull", it) }
        kit.switchRow(g, 4, c("#34C759"), "Hanya saat layar terkunci", cfg.callLockedOnly) { cfg.put("callLockedOnly", it) }
        kit.footer(col, "Panggilan masuk (telepon biasa, WhatsApp, dan aplikasi lain yang memakai notifikasi panggilan) tampil layar penuh: geser tombol putih untuk menjawab. Tombol Kembali (gesture atau tombol bawah) menolak panggilan masuk atau mengakhiri panggilan. Setelah dijawab dari layar ini, tampil layar panggilan berlangsung; ketuk bagian atasnya untuk memperkecil, dan ketuk pulau panggilan di status bar untuk membukanya lagi.")
        kit.header(col, "Wallpaper")
        val g2 = kit.group(col)
        kit.row(g2, 4, c("#0A84FF"), "Pilih wallpaper", null, { pickCallBg() }, pal.blue)
        kit.row(g2, 4, c("#FF3B30"), "Hapus wallpaper", null, {
            java.io.File(filesDir, "call_bg.jpg").delete()
            cfg.put("callBgVer", cfg.i("callBgVer", 0) + 1)
        }, pal.blue)
        kit.footer(col, "Wallpaper dipakai di layar panggilan masuk dan berlangsung untuk semua aplikasi, termasuk WhatsApp. Tanpa wallpaper dipakai latar gradasi.")
        kit.header(col, "Coba")
        val g3 = kit.group(col)
        kit.row(g3, 4, c("#34C759"), "Tampilkan panggilan masuk", null, {
            cfg.sp.edit().putLong("demoCall", System.currentTimeMillis()).apply()
        }, pal.blue)
        kit.footer(col, "Pastikan layanan aksesibilitas aktif. Geser untuk menjawab lalu lihat layar berlangsung; tekan Kembali untuk menutup.")
    }

    private fun pickCallBg() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
        try { startActivityForResult(Intent.createChooser(i, "Pilih wallpaper"), 4711) } catch (_: Throwable) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 4711 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var ss = 1
                while (o.outWidth / ss > 1440 || o.outHeight / ss > 2560) ss *= 2
                val bm = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = ss }) }
                if (bm != null) {
                    java.io.FileOutputStream(java.io.File(filesDir, "call_bg.jpg")).use { bm.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    bm.recycle()
                    runOnUiThread { cfg.put("callBgVer", cfg.i("callBgVer", 0) + 1) }
                }
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun pageVolume(): View = page("Volume", "System UI") { col ->
        volumePreview(col)
        val g = kit.group(col)
        kit.switchRow(g, 16, c("#FF2D55"), "Volume iOS 27", cfg.volume) { cfg.put("volume", it) }
        kit.footer(col, "Mengganti panel volume bawaan Android dengan pill kaca cair iOS 27. Tombol volume ditangani layanan ini, jadi aplikasi yang memakai tombol volume (mis. rana kamera) tidak menerimanya saat fitur aktif.")
        kit.header(col, "Tampilan")
        val g2 = kit.group(col)
        kit.switchRow(g2, 16, c("#FF2D55"), "Judul \"Volume\"", cfg.volLabel) { cfg.put("volLabel", it) }
        kit.switchRow(g2, 16, c("#FF2D55"), "Kaca refraksi asli", cfg.volReal) { cfg.put("volReal", it) }
        kit.sliderRow(g2, "Transparansi kaca", 0, 100, cfg.volClear, "%") { cfg.put("volClear", it) }
        kit.footer(col, "Kaca refraksi asli memotret layar sesaat sebelum pill muncul agar tepi pill membelokkan latar seperti lensa. Bila dimatikan atau gagal, dipakai kaca tint biasa.")
        kit.header(col, "Ukuran & Posisi")
        val g3 = kit.group(col)
        kit.sliderRow(g3, "Ukuran", 70, 140, cfg.volScale, "%") { cfg.put("volScale", it) }
        kit.sliderRow(g3, "Posisi vertikal", 15, 75, cfg.volY, "%") { cfg.put("volY", it) }
        kit.sliderRow(g3, "Jarak dari tepi kiri", 0, 40, cfg.volX, "") { cfg.put("volX", it) }
        kit.header(col, "Interaksi")
        val g4 = kit.group(col)
        kit.switchRow(g4, 16, c("#FF2D55"), "Geser pill untuk mengatur", cfg.volTouch) { cfg.put("volTouch", it) }
        kit.footer(col, "Getaran saat menggeser mengikuti pengaturan Getaran di Gesture. Saat landscape, pill tampil mendatar di tengah atas.")
        kit.header(col, "Coba")
        val g5 = kit.group(col)
        kit.row(g5, 16, c("#FF2D55"), "Tampilkan volume", null, {
            cfg.sp.edit().putLong("demoVolume", System.currentTimeMillis()).apply()
        }, pal.blue)
    }

    private fun pageGesture(): View = page("Gesture", "System UI") { col ->
        previewFrame(col, 0, true)
        kit.footer(col, "Coba geser garis di pratinjau: ikut jari dengan efek karet lalu memantul balik.")
        kit.header(col, "Home Indicator")
        val g = kit.group(col)
        kit.switchRow(g, 2, c("#8E8E93"), "Usap naik: Home", cfg.gHome) { cfg.put("gHome", it) }
        kit.switchRow(g, 2, c("#8E8E93"), "Usap naik & tahan: Recent", cfg.gRecents) { cfg.put("gRecents", it) }
        kit.switchRow(g, 2, c("#8E8E93"), "Usap samping: app sebelumnya", cfg.gSwitch) { cfg.put("gSwitch", it) }
        kit.header(col, "Pelaksana")
        val g2 = kit.group(col)
        kit.segRow(g2, "Mode", listOf("Otomatis", "Sendiri", "Tampilan"), cfg.ownGesture) { cfg.put("ownGesture", it) }
        kit.footer(col, "Otomatis dan Sendiri: aksi (Home, Recent, pindah app) dijalankan aplikasi ini, jadi swipe pada garis berfungsi di semua mode navigasi Android. Tampilan: garis hanya beranimasi, tanpa aksi.")
        kit.header(col, "Umpan balik")
        val g3 = kit.group(col)
        kit.switchRow(g3, 5, c("#AF52DE"), "Getaran", cfg.haptic) { cfg.put("haptic", it) }
        kit.switchRow(g3, 5, c("#AF52DE"), "Animasi saat disentuh", cfg.touchAnim) { cfg.put("touchAnim", it) }
        kit.footer(col, "Matikan animasi sentuh bila gesture sistem terasa terganggu; garis lalu murni tampilan.")
        kit.header(col, "Status Bar")
        val g4 = kit.group(col)
        kit.switchRow(g4, 0, c("#0A84FF"), "Tarik turun dari status bar", cfg.topGesture) { cfg.put("topGesture", it) }
        kit.footer(col, "Dari kiri atau tengah: Notifikasi. Dari kanan: Pusat Kontrol (Quick Settings). Status bar ikut tertarik lalu memantul.")
        kit.header(col, "Tepi Layar")
        val g5 = kit.group(col)
        kit.segRow(g5, "Usap dari tepi kiri: Kembali", listOf("Otomatis", "Selalu", "Mati"), cfg.edgeBack) { cfg.put("edgeBack", it) }
        kit.footer(col, "Otomatis: aktif hanya bila Android memakai 3 tombol (gesture Android sudah punya gesture kembali sendiri).")
    }

    private fun pageAdvanced(): View = page("Lanjutan", "System UI") { col ->
        val g = kit.group(col)
        kit.switchRow(g, 7, c("#8E8E93"), "Sembunyikan ikon bawaan", cfg.hideStock) { cfg.put("hideStock", it) }
        kit.footer(col, "Menghilangkan ikon status bar bawaan Android dan pill gesture bawaan. Butuh izin Setelan Sistem lewat adb (lihat Layanan & Izin). Tanpa izin, ikon bawaan tetap tertutup oleh Latar Otomatis.")
    }
}
