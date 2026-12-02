package com.fengios.systemui27

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var cfg: Cfg
    private lateinit var statusTv: TextView
    private lateinit var root: LinearLayout

    private val bg = Color.parseColor("#0B1020")
    private val fg = Color.WHITE
    private val dim = Color.parseColor("#9AA4BF")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        cfg = Cfg(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(40))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        })

        text("iOS 27 System UI", 26f, fg, true)
        text("Status bar + home indicator bergaya iOS 27", 14f, dim, false)
        statusTv = text("", 14f, fg, true).also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(16) }

        button("1. Aktifkan layanan (Aksesibilitas)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("2. Izinkan baca status telepon (sinyal & 5G/LTE)") {
            requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 1)
        }

        header("Tampilan")
        switch("Status bar iOS", "status", true)
        switch("Home indicator (navigation bar)", "nav", true)
        switch("Dynamic Island", "island", true)
        switch("Persentase di dalam baterai", "pctIn", true)
        switch("Sembunyikan status bar saat landscape", "hideLand", true)
        switch("Sembunyikan garis di layar utama (muncul saat disentuh)", "hideLauncher", true)
        switch("Tutup bar navigasi bawaan dengan warna otomatis", "navCover", true)

        header("Latar status bar")
        radio("bgMode", listOf("Transparan", "Warna otomatis", "Glass (blur)"), 1)
        header("Warna ikon")
        radio("iconMode", listOf("Otomatis", "Putih", "Hitam"), 0)

        header("Dynamic Island")
        seek("Lebar", "islandW", 80, 200, 126)
        seek("Tinggi", "islandH", 24, 50, 37)
        seek("Jarak dari atas", "islandTop", 0, 30, 11)

        header("Home indicator")
        seek("Ketebalan garis", "lineThick", 3, 9, 5)
        seek("Panjang garis", "lineW", 90, 180, 134)

        header("Lanjutan (opsional)")
        switch("Sembunyikan ikon status bar bawaan (perlu izin adb)", "hideStock", false)
        text(
            "Izin sekali lewat adb/Termux:\npm grant $packageName android.permission.WRITE_SECURE_SETTINGS",
            12f, dim, false
        ).setTextIsSelectable(true)
        text(
            "Catatan: pakai mode \"Warna otomatis\" bila ikon bawaan masih terlihat di belakang. Gesture: usap naik = Home, usap naik lalu tahan = Recent, usap samping = Kembali.",
            12f, dim, false
        )
    }

    override fun onResume() {
        super.onResume()
        val on = accOn()
        statusTv.text = if (on) "Layanan: AKTIF" else "Layanan: belum aktif"
        statusTv.setTextColor(if (on) Color.parseColor("#34C759") else Color.parseColor("#FF9F0A"))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) {
            cfg.sp.edit().putLong("permTick", System.currentTimeMillis()).apply()
        }
    }

    private fun accOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains(IosSystemService::class.java.name)
    }

    // ---- helper UI ----
    private fun text(t: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            this.text = t; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
            root.addView(this)
        }

    private fun header(t: String) {
        text(t, 13f, Color.parseColor("#6E7BA8"), true).also {
            (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(24)
        }
    }

    private fun button(t: String, click: () -> Unit) {
        root.addView(Button(this).apply {
            text = t; isAllCaps = false
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun switch(label: String, key: String, def: Boolean) {
        root.addView(Switch(this).apply {
            text = label; setTextColor(fg); textSize = 15f
            isChecked = cfg.b(key, def)
            setOnCheckedChangeListener { _, v -> cfg.put(key, v) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun radio(key: String, opts: List<String>, def: Int) {
        val g = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val ids = opts.map { View.generateViewId() }
        opts.forEachIndexed { i, o ->
            g.addView(RadioButton(this).apply { id = ids[i]; text = o; setTextColor(fg) })
        }
        g.check(ids[cfg.i(key, def).coerceIn(0, opts.size - 1)])
        g.setOnCheckedChangeListener { _, id -> cfg.put(key, ids.indexOf(id)) }
        root.addView(g, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    private fun seek(label: String, key: String, min: Int, max: Int, def: Int) {
        val cur = cfg.i(key, def).coerceIn(min, max)
        val tv = text("$label: $cur", 14f, fg, false)
        root.addView(SeekBar(this).apply {
            this.max = max - min
            progress = cur - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    tv.text = "$label: ${p + min}"
                    if (fromUser) cfg.put(key, p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(-1, -2))
    }
}
