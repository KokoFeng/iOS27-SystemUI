package com.fengios.systemui27

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.RectF
import android.media.session.MediaController
import android.os.SystemClock
import kotlin.math.abs

/** Jenis aktivitas Dynamic Island. prio lebih besar = lebih diutamakan. */
enum class IslandType(val key: String, val prio: Int, val label: String, val canExpand: Boolean) {
    CALL_IN("callin", 100, "Panggilan masuk", true),
    CALL("call", 90, "Panggilan berlangsung", true),
    AIRPODS("airpods", 88, "Koneksi AirPods / headset", true),
    MESSAGE("message", 86, "Pesan masuk", true),
    SILENT("silent", 84, "Mode senyap", false),
    CHARGE("charge", 80, "Pengisian daya", false),
    TIMER("timer", 70, "Timer", true),
    REC_SCREEN("recscreen", 68, "Rekam layar", true),
    REC_VOICE("recvoice", 66, "Rekam suara", true),
    STOPWATCH("stopwatch", 60, "Stopwatch", true),
    NAV("nav", 50, "Navigasi Maps", true),
    DOWNLOAD("download", 40, "Unduhan file", true),
    MUSIC("music", 30, "Pemutar musik", true)
}

/** Data satu aktivitas yang sedang tampil di island. Diubah di tempat agar pembaruan real-time tidak memicu transisi ulang. */
class Act(val type: IslandType) {
    var key = ""
    var src = ""
    var title = ""
    var text = ""
    var sub = ""
    var short = ""
    var pkg = ""
    var art: Bitmap? = null
    var artMask = false
    var appIcon: Bitmap? = null
    var accent = 0
    var progress = -1f
    var playing = true
    var done = false

    // penghitung waktu (timer, stopwatch, panggilan, rekam)
    var baseMs = 0L          // elapsedRealtime: awal (naik) atau akhir (turun)
    var countDown = false
    var totalMs = 0L
    var pausedMs = -1L

    // musik
    var posMs = 0L
    var durMs = 0L
    var posAt = 0L
    var speed = 1f
    var ctrl: MediaController? = null

    // pengisian daya / senyap / headset
    var pct = 0
    var red = false
    var ringer = 2
    var battery = -1

    // pesan: isi lengkap, gambar kiriman, balasan langsung
    var pic: Bitmap? = null
    var lines: List<String> = emptyList()
    var full = false
    var held = false
    var stage = 0                 // pesan: 0 = banner ringkas, 1 = terbuka (isi lengkap + balas)
    var replyIntent: PendingIntent? = null
    var replyRi: android.app.RemoteInput? = null

    var startedAt = SystemClock.uptimeMillis()
    var endAt = 0L
    var exp = false
    var collapseAt = 0L
    var seq = 0L

    var actions = HashMap<String, PendingIntent>()
    var open: PendingIntent? = null
    var onAction: ((String) -> Unit)? = null

    val canReply: Boolean get() = (replyIntent != null && replyRi != null) || src == "demo"

    fun counter(): Long {
        if (pausedMs >= 0) return pausedMs
        val n = SystemClock.elapsedRealtime()
        return if (countDown) maxOf(0L, baseMs - n) else maxOf(0L, n - baseMs)
    }

    fun position(): Long {
        if (!playing) return posMs
        val v = posMs + ((SystemClock.elapsedRealtime() - posAt) * speed).toLong()
        return if (durMs > 0) v.coerceIn(0L, durMs) else maxOf(0L, v)
    }
}

class Region(val id: String, val r: RectF)

/** Pegas fisik (massa-pegas-peredam). Mempertahankan kecepatan saat target berubah, jadi transisi antaraktivitas tetap mulus. */
class Sp(var v: Float, var z: Float = 0.8f, var w: Float = 18f) {
    var tgt = v
    var vel = 0f

    fun set(x: Float) { v = x; tgt = x; vel = 0f }

    fun step(dt: Float): Boolean {
        if (v == tgt && vel == 0f) return false
        val n = (dt / 0.004f).toInt().coerceIn(1, 16)
        val h = dt / n
        repeat(n) {
            val a = -w * w * (v - tgt) - 2f * z * w * vel
            vel += a * h
            v += vel * h
        }
        if (abs(v - tgt) < 0.02f && abs(vel) < 0.3f) { v = tgt; vel = 0f; return false }
        return true
    }
}

/** Jembatan antara sumber data (listener notifikasi, receiver) dan mesin island yang hidup di StatusBarView. */
object IslandBus {
    /** dipanggil mesin island saat aktivitas panggilan berubah; layar panggilan penuh ikut menyinkronkan diri */
    @Volatile var callSync: (() -> Unit)? = null
    /** island panggilan diketuk: true = layar panggilan penuh dibuka (bukan aplikasi telepon) */
    @Volatile var callOpen: ((Act) -> Boolean)? = null
    @Volatile var engine: IslandEngine? = null
    @Volatile var cfg: Cfg? = null
    @Volatile var fgPkg = ""
    @Volatile var screenOn = true

    fun on(t: IslandType): Boolean {
        val c = cfg ?: return true
        return c.b("isl_all", true) && c.b("isl_" + t.key, true)
    }
}
