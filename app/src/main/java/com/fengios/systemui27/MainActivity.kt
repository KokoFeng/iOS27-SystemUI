package com.fengios.systemui27

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private var profileSub: TextView? = null
    private var pvStatus: StatusBarView? = null
    private var pvHome: HomeBarView? = null
    private var inSetupStep = -1

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshPreview() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        cfg = Cfg(this)
        pal = Pal(this)
        kit = IosKit(this, pal)
        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.bg
        var f = 0
        if (!pal.dark) f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = f
        root = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        setContentView(root)
        if (!cfg.b("setupDone", false)) showSetup(0, true) else showSettings()
    }

    override fun onResume() {
        super.onResume()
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

    private fun refreshState() {
        val on = accOn()
        setupStatus?.let {
            it.text = if (on) "Layanan aktif" else "Layanan belum aktif"
            it.setTextColor(if (on) pal.green else Color.parseColor("#FF9F0A"))
        }
        (accRight?.getChildAt(0) as? TextView)?.text = if (on) "Aktif" else "Mati"
        (permRight?.getChildAt(0) as? TextView)?.text = if (permOn()) "Diizinkan" else "Belum"
        profileSub?.text = if (on) "Layanan aktif" else "Layanan belum aktif"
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
            this.text = text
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
        // bar atas: tombol kembali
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
        fun primary(t: String, c: () -> Unit) = bottom.addView(capsule(t, true, c), LinearLayout.LayoutParams(-1, dp(56)))
        fun secondary(t: String, c: () -> Unit) =
            bottom.addView(capsule(t, false, c), LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(6) })

        when (i) {
            0 -> {
                val g = kit.tv(greets[0], 60f, pal.label).apply {
                    typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL); gravity = Gravity.CENTER
                }
                mid.addView(g)
                mid.addView(body("iOS 27 System UI").apply { setPadding(0, dp(16), 0, 0) })
                var n = 0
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
                hero(4, Color.parseColor("#34C759"))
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
                hero(6, Color.parseColor("#5856D6"))
                mid.addView(bigTitle("Izin Sinyal"))
                mid.addView(body("Dibutuhkan untuk menampilkan kekuatan sinyal dan jenis jaringan (5G/LTE) secara real-time.").apply { setPadding(0, dp(12), 0, 0) })
                primary("Izinkan") { requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 1) }
                secondary("Lewati") { showSetup(3, true) }
            }
            else -> {
                hero(5, Color.parseColor("#FFCC00"))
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

    // ==================================================================== SETTINGS (ala Pengaturan iOS)

    private fun refreshPreview() {
        val c = Cfg(this)
        pvStatus?.applyCfg(c)
        pvHome?.let {
            it.thick = c.lineThick.toFloat(); it.lineW = c.lineW.toFloat()
            (it.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.width = dp(c.lineW + 44); it.layoutParams = lp
            }
        }
    }

    private fun showSettings() {
        stopGreet()
        inSetupStep = -1
        root.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(44), 0, dp(48)) }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(col) }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        // top bar kecil yang muncul saat scroll
        val bar = FrameLayout(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        val smallTitle = kit.tv("System UI", 17f, pal.label, true).apply { alpha = 0f; gravity = Gravity.CENTER }
        bar.addView(smallTitle, FrameLayout.LayoutParams(-1, -1).apply { gravity = Gravity.CENTER })
        val hair = View(this).apply { setBackgroundColor(pal.sep); alpha = 0f }
        bar.addView(hair, FrameLayout.LayoutParams(-1, 1).apply { gravity = Gravity.BOTTOM })
        root.addView(bar, FrameLayout.LayoutParams(-1, dp(44)))
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            val f = ((y - dp(34)) / dp(24).toFloat()).coerceIn(0f, 1f)
            smallTitle.alpha = f; hair.alpha = f
            bar.setBackgroundColor(Color.argb((235 * f).toInt(), Color.red(pal.bg), Color.green(pal.bg), Color.blue(pal.bg)))
        }

        col.addView(kit.tv("System UI", 34f, pal.label).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setPadding(dp(32), dp(6), dp(16), dp(10))
        })

        // ---- profil ----
        val g0 = kit.group(col)
        val prof = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)) }
        prof.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher)
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }, LinearLayout.LayoutParams(dp(60), dp(60)).apply { rightMargin = dp(16) })
        val pc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pc.addView(kit.tv("iOS 27 System UI", 20f, pal.label, true))
        profileSub = kit.tv("", 14f, pal.sec).apply { setPadding(0, dp(4), 0, 0) }
        pc.addView(profileSub)
        prof.addView(pc, LinearLayout.LayoutParams(0, -2, 1f))
        g0.addView(prof)

        // ---- pratinjau ----
        kit.header(col, "Pratinjau")
        val frame = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#14307A"), Color.parseColor("#2F8DE8"), Color.parseColor("#7FD6C8"))).apply { cornerRadius = dp(26).toFloat() }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        val sv = StatusBarView(this).apply {
            statusH = dp(58).toFloat()
            battery = 87; signal = 4; wifi = 3; timeText = "9:41"
            iconColor = Color.WHITE; applyCfg(cfg)
        }
        frame.addView(sv, FrameLayout.LayoutParams(-1, dp(62)))
        val hb = HomeBarView(this).apply { thick = cfg.lineThick.toFloat(); lineW = cfg.lineW.toFloat(); lineColor = Color.WHITE }
        frame.addView(hb, FrameLayout.LayoutParams(dp(cfg.lineW + 44), dp(30)).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL })
        pvStatus = sv; pvHome = hb
        col.addView(frame, LinearLayout.LayoutParams(-1, dp(190)).apply { setMargins(dp(16), 0, dp(16), 0) })

        val gp = kit.group(col)
        (gp.layoutParams as LinearLayout.LayoutParams).topMargin = dp(14)
        kit.row(gp, 5, Color.parseColor("#FFCC00"), "Putar animasi pengisian daya", null, {
            sv.playCharge(87)
            cfg.sp.edit().putLong("testTick", System.currentTimeMillis()).apply()
        }, pal.blue)

        // ---- layanan ----
        kit.header(col, "Layanan")
        val g1 = kit.group(col)
        accRight = kit.valueChevron("")
        kit.row(g1, 4, Color.parseColor("#34C759"), "Layanan Aksesibilitas", accRight, {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        permRight = kit.valueChevron("")
        kit.row(g1, 6, Color.parseColor("#5856D6"), "Izin Status Telepon", permRight, {
            requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 1)
        })
        kit.footer(col, "Izin telepon dipakai untuk sinyal dan jenis jaringan (5G/LTE).")

        // ---- status bar ----
        kit.header(col, "Status Bar")
        val g2 = kit.group(col)
        kit.switchRow(g2, 0, Color.parseColor("#0A84FF"), "Status bar iOS", cfg.status) { cfg.put("status", it) }
        kit.switchRow(g2, 7, Color.parseColor("#8E8E93"), "Persentase di dalam baterai", cfg.percentInside) { cfg.put("pctIn", it) }
        kit.switchRow(g2, 7, Color.parseColor("#8E8E93"), "Sembunyikan saat landscape", cfg.hideLandscape) { cfg.put("hideLand", it) }
        kit.segRow(g2, "Latar", listOf("Transparan", "Otomatis", "Glass"), cfg.bgMode) { cfg.put("bgMode", it) }
        kit.segRow(g2, "Warna ikon", listOf("Otomatis", "Putih", "Hitam"), cfg.iconMode) { cfg.put("iconMode", it) }
        kit.footer(col, "Mode “Otomatis” menutup ikon status bar bawaan Android dengan warna latar aplikasi.")

        kit.header(col, "Ukuran & Jarak")
        val g3 = kit.group(col)
        kit.sliderRow(g3, "Ukuran jam", 12, 26, cfg.timeSize, " pt") { cfg.put("timeSize", it) }
        kit.sliderRow(g3, "Ukuran ikon", 60, 160, cfg.iconScale, "%") { cfg.put("iconScale", it) }
        kit.sliderRow(g3, "Jarak antar ikon", 0, 24, cfg.iconGap, "") { cfg.put("iconGap", it) }
        kit.sliderRow(g3, "Geser jam (kiri/kanan)", -40, 60, cfg.timeDx, "") { cfg.put("timeDx", it) }
        kit.sliderRow(g3, "Geser ikon (kiri/kanan)", -60, 40, cfg.iconsDx, "") { cfg.put("iconsDx", it) }
        kit.sliderRow(g3, "Posisi vertikal", -12, 12, cfg.rowDy, "") { cfg.put("rowDy", it) }

        kit.header(col, "Dynamic Island")
        val g4 = kit.group(col)
        kit.switchRow(g4, 1, Color.parseColor("#3A3A3C"), "Dynamic Island", cfg.island) { cfg.put("island", it) }
        kit.sliderRow(g4, "Lebar", 80, 200, cfg.islandW, "") { cfg.put("islandW", it) }
        kit.sliderRow(g4, "Tinggi", 24, 50, cfg.islandH, "") { cfg.put("islandH", it) }
        kit.sliderRow(g4, "Jarak dari atas", 0, 30, cfg.islandTop, "") { cfg.put("islandTop", it) }

        kit.header(col, "Home Indicator")
        val g5 = kit.group(col)
        kit.switchRow(g5, 2, Color.parseColor("#8E8E93"), "Home indicator", cfg.nav) { cfg.put("nav", it) }
        kit.segRow(g5, "Gesture", listOf("Otomatis", "Sendiri", "Tampilan"), cfg.ownGesture) { cfg.put("ownGesture", it) }
        kit.sliderRow(g5, "Ketebalan garis", 3, 9, cfg.lineThick, "") { cfg.put("lineThick", it) }
        kit.sliderRow(g5, "Panjang garis", 90, 180, cfg.lineW, "") { cfg.put("lineW", it) }
        kit.switchRow(g5, 2, Color.parseColor("#8E8E93"), "Sembunyikan di layar utama", cfg.hideOnLauncher) { cfg.put("hideLauncher", it) }
        kit.switchRow(g5, 2, Color.parseColor("#8E8E93"), "Tutup pill bawaan Android", cfg.navCover) { cfg.put("navCover", it) }
        kit.footer(col, "Otomatis: gesture sendiri hanya dipakai bila Android memakai 3 tombol. Pada gesture Android, area sentuh tidak diambil sama sekali. Jendela garis hanya seukuran garis, jadi ikon panah dan keyboard di bar bawah tetap berfungsi.")

        kit.header(col, "Lanjutan")
        val g6 = kit.group(col)
        kit.switchRow(g6, 7, Color.parseColor("#8E8E93"), "Sembunyikan ikon status bar bawaan", cfg.hideStock) { cfg.put("hideStock", it) }
        kit.row(g6, -1, 0, "Ulangi Setup", kit.valueChevron(""), {
            cfg.put("setupDone", false)
            root.removeAllViews()
            showSetup(0, true)
        })
        kit.footer(col, "Opsional (sekali lewat adb/Termux):\npm grant $packageName android.permission.WRITE_SECURE_SETTINGS").setTextIsSelectable(true)

        refreshState()
    }
}
