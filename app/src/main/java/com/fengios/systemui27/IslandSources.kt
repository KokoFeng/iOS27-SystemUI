package com.fengios.systemui27

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaMetadata
import android.media.MediaRecorder
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import kotlin.math.max

/**
 * Semua sumber data Dynamic Island: notifikasi (panggilan, timer, stopwatch, navigasi, rekam layar, unduhan, pesan),
 * sesi media (musik), status telepon, headset Bluetooth, mode senyap dan perekaman suara.
 * Dipanggil di thread utama.
 */
object IslandSources {
    private val h = Handler(Looper.getMainLooper())
    private fun eng() = IslandBus.engine
    private fun up() = SystemClock.uptimeMillis()

    var listener: NotificationListenerService? = null

    private val CLOCK = Regex("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val DIST = Regex("^\\s*(in |dalam )?\\d+([.,]\\d+)?\\s?(m|km|ft|mi|yd|meter|kilometer)\\b", RegexOption.IGNORE_CASE)
    private val ETA = Regex("(\\d+\\s?(h|hr|jam|j)\\s?)?\\d+\\s?(min|mnt|menit)\\b", RegexOption.IGNORE_CASE)

    private fun parseClock(s: String): Long? {
        val m = CLOCK.find(s) ?: return null
        val a = m.groupValues[1].toLong()
        val b = m.groupValues[2].toLong()
        val c = m.groupValues[3]
        return if (c.isEmpty()) (a * 60 + b) * 1000 else (a * 3600 + b * 60 + c.toLong()) * 1000
    }

    // ------------------------------------------------------------------ bitmap

    private fun toBmp(d: Drawable?, size: Int = 128): Bitmap? {
        d ?: return null
        if (d is BitmapDrawable && d.bitmap != null) {
            val b = d.bitmap
            return if (b.width > 256) Bitmap.createScaledBitmap(b, 192, (192f * b.height / b.width).toInt().coerceAtLeast(1), true) else b
        }
        val w = if (d.intrinsicWidth > 0) minOf(d.intrinsicWidth, 192) else size
        val hh = if (d.intrinsicHeight > 0) minOf(d.intrinsicHeight, 192) else size
        val bm = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bm)
        d.setBounds(0, 0, w, hh)
        d.draw(cv)
        return bm
    }

    private fun iconBmp(ctx: Context, ic: Icon?): Bitmap? = runCatching { toBmp(ic?.loadDrawable(ctx)) }.getOrNull()

    private fun appIcon(ctx: Context, pkg: String): Bitmap? =
        runCatching { toBmp(ctx.packageManager.getApplicationIcon(pkg), 64) }.getOrNull()

    private fun isMask(b: Bitmap): Boolean =
        runCatching { Color.alpha(b.getPixel(0, 0)) == 0 && Color.alpha(b.getPixel(b.width - 1, b.height - 1)) == 0 }.getOrDefault(false)

    private fun dominant(bm: Bitmap): Int = runCatching {
        val s = Bitmap.createScaledBitmap(bm, 8, 8, true)
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (x in 0 until 8) for (y in 0 until 8) {
            val px = s.getPixel(x, y)
            val hsv = FloatArray(3); Color.colorToHSV(px, hsv)
            val wgt = (1 + (hsv[1] * 6).toInt()).toLong()
            r += Color.red(px) * wgt; g += Color.green(px) * wgt; b += Color.blue(px) * wgt; n += wgt
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt()), hsv)
        hsv[1] = max(hsv[1], 0.55f); hsv[2] = max(hsv[2], 0.9f)
        Color.HSVToColor(hsv)
    }.getOrDefault(0)

    private fun mapActions(a: Act, n: Notification, rules: List<Pair<String, Regex>>) {
        a.actions.clear()
        val list = n.actions ?: return
        for (ac in list) {
            val pi = ac.actionIntent ?: continue
            val t = ac.title?.toString()?.lowercase().orEmpty()
            for ((id, rx) in rules) if (!a.actions.containsKey(id) && rx.containsMatchIn(t)) { a.actions[id] = pi; break }
        }
    }

    private fun rx(s: String) = Regex(s, RegexOption.IGNORE_CASE)

    // ------------------------------------------------------------------ notifikasi

    /** pindai ulang semua notifikasi + sesi musik (dipanggil saat mesin island siap) */
    fun resync(ctx: Context) {
        val l = listener ?: return
        runCatching { l.activeNotifications?.forEach { onPosted(ctx, it, true) } }
        refreshMusic(ctx)
    }

    fun onPosted(ctx: Context, sbn: StatusBarNotification, initial: Boolean) {
        val e = eng() ?: return
        runCatching { handle(ctx, e, sbn, initial) }
    }

    private fun handle(ctx: Context, e: IslandEngine, sbn: StatusBarNotification, initial: Boolean) {
        val n = sbn.notification ?: return
        val pkg = sbn.packageName
        if (pkg == ctx.packageName) return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val cat = n.category.orEmpty()
        val hay = "$title $text $sub ${n.channelId.orEmpty()} $pkg".lowercase()
        val ongoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val chrono = ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val countDown = ex.getBoolean("android.chronometerCountDown")
        val pMax = ex.getInt(Notification.EXTRA_PROGRESS_MAX)
        val pNow = ex.getInt(Notification.EXTRA_PROGRESS)
        val hasProg = pMax > 0 && !ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)

        // unduhan selesai (notifikasi yang sama berganti tanpa progres)
        e.acts.firstOrNull { it.type == IslandType.DOWNLOAD && it.key == sbn.key }?.let { a ->
            if (!hasProg && !initial) { finishDownload(e, a); return }
        }

        when {
            cat == Notification.CATEGORY_CALL -> call(ctx, e, sbn, n, ex, title, text, chrono)
            pkg.contains("clock") -> clock(ctx, e, sbn, n, hay, title, text, chrono, countDown)
            ongoing && isScreenRec(hay) -> screenRec(e, sbn, n, chrono)
            ongoing && isNav(pkg, cat) -> nav(ctx, e, sbn, n, title, text, sub)
            hasProg && isDownload(pkg, hay) -> download(ctx, e, sbn, n, title, text, pNow, pMax)
            !ongoing && !initial && isMessage(pkg, cat, ex, n) -> message(ctx, e, sbn, n, title, text)
        }
    }

    // ---- panggilan

    private fun call(ctx: Context, e: IslandEngine, sbn: StatusBarNotification, n: Notification, ex: android.os.Bundle,
                     title: String, text: String, chrono: Boolean) {
        val type = ex.getInt("android.callType", 0)
        val incoming = type == 1 || (type != 2 && !chrono)
        val name = title.ifEmpty { text }
        if (incoming) {
            if (!IslandBus.on(IslandType.CALL_IN)) return
            val existed = e.has(IslandType.CALL_IN)
            val a = e.obtain(IslandType.CALL_IN)
            a.key = sbn.key; a.src = "notif"; a.pkg = sbn.packageName
            a.title = name
            a.sub = if (text.isNotEmpty() && text != name) text else "Panggilan masuk"
            a.art = iconBmp(ctx, n.getLargeIcon())
            a.open = n.contentIntent
            mapActions(a, n, listOf("accept" to rx("answer|jawab|terima|accept|angkat"), "decline" to rx("decline|tolak|reject|dismiss|abaikan|hang|tutup")))
            a.onAction = { id -> telecom(ctx, id) }
            if (!existed) { a.exp = true; a.collapseAt = up() + 15000L }
            e.commit(a, !existed)
        } else {
            e.end(IslandType.CALL_IN)
            if (!IslandBus.on(IslandType.CALL)) return
            val existed = e.has(IslandType.CALL)
            val a = e.obtain(IslandType.CALL)
            a.key = sbn.key; a.src = "notif"; a.pkg = sbn.packageName
            a.title = name
            val w = n.`when`
            val el = SystemClock.elapsedRealtime()
            if (chrono && w > 0L) a.baseMs = el - (System.currentTimeMillis() - w).coerceAtLeast(0L)
            else if (!existed) a.baseMs = el
            a.art = iconBmp(ctx, n.getLargeIcon())
            a.open = n.contentIntent
            mapActions(a, n, listOf("end" to rx("hang|akhiri|end|tutup|putus|selesai|disconnect|leave")))
            a.onAction = { id -> telecom(ctx, id) }
            e.commit(a, !existed)
        }
    }

    private fun telecom(ctx: Context, id: String) {
        runCatching {
            if (ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return
            val tm = ctx.getSystemService(TelecomManager::class.java) ?: return
            when (id) {
                "accept" -> tm.acceptRingingCall()
                "decline", "end" -> tm.endCall()
                else -> Unit
            }
        }
    }

    /** cadangan bila akses notifikasi belum aktif: status panggilan dari TelephonyManager */
    fun phoneState(ctx: Context, state: Int) {
        val e = eng() ?: return
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                if (e.has(IslandType.CALL_IN) || !IslandBus.on(IslandType.CALL_IN)) return
                val a = e.obtain(IslandType.CALL_IN)
                a.src = "tel"; a.title = "Panggilan masuk"; a.sub = ""
                a.onAction = { id -> telecom(ctx, id) }
                a.exp = true; a.collapseAt = up() + 15000L
                e.commit(a, true)
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                e.acts.firstOrNull { it.type == IslandType.CALL_IN }?.let { if (it.src == "tel") e.end(IslandType.CALL_IN) }
                if (e.has(IslandType.CALL) || !IslandBus.on(IslandType.CALL)) return
                val a = e.obtain(IslandType.CALL)
                a.src = "tel"; a.title = "Panggilan"; a.baseMs = SystemClock.elapsedRealtime()
                a.onAction = { id -> telecom(ctx, id) }
                e.commit(a, true)
            }
            else -> {
                e.acts.firstOrNull { it.type == IslandType.CALL_IN }?.let { if (it.src == "tel") e.end(IslandType.CALL_IN) }
                e.acts.firstOrNull { it.type == IslandType.CALL }?.let { if (it.src == "tel") e.end(IslandType.CALL) }
            }
        }
    }

    // ---- timer & stopwatch

    private fun clock(ctx: Context, e: IslandEngine, sbn: StatusBarNotification, n: Notification, hay: String,
                      title: String, text: String, chrono: Boolean, countDown: Boolean) {
        val isSw = hay.contains("stopwatch")
        val isTm = !isSw && (countDown || hay.contains("timer") || hay.contains("pengatur waktu") || hay.contains("hitung mundur"))
        if (!isSw && !isTm) return
        val type = if (isSw) IslandType.STOPWATCH else IslandType.TIMER
        if (!IslandBus.on(type)) return
        val existed = e.has(type)
        val a = e.obtain(type)
        a.key = sbn.key; a.src = "notif"; a.pkg = sbn.packageName
        a.countDown = isTm
        a.open = n.contentIntent
        val el = SystemClock.elapsedRealtime()
        val parsed = parseClock("$title $text")
        val w = n.`when`
        if (chrono && w > 0L) {
            val delta = w - System.currentTimeMillis()
            a.baseMs = if (isTm) el + max(0L, delta) else el - max(0L, -delta)
            a.pausedMs = -1L
        } else if (parsed != null) {
            val paused = n.actions?.any { it.title?.toString()?.lowercase()?.contains(Regex("resume|lanjut|mulai|start|play")) == true } == true
            if (paused) a.pausedMs = parsed
            else { a.pausedMs = -1L; a.baseMs = if (isTm) el + parsed else el - parsed }
        } else return
        if (isTm && a.counter() > a.totalMs) a.totalMs = a.counter()
        mapActions(a, n, listOf(
            "pause" to rx("pause|jeda|resume|lanjut|start|mulai|play"),
            "lap" to rx("lap|putaran"),
            "stop" to rx("stop|delete|hapus|reset|batal|cancel|dismiss|hentikan")
        ))
        if (!existed) { a.exp = true; a.collapseAt = up() + 2500L }
        e.commit(a, !existed)
    }

    // ---- rekam layar

    private fun isScreenRec(hay: String) = listOf(
        "screen record", "screenrecord", "screen_record", "perekam layar", "rekam layar", "perekaman layar", "pengrekam layar"
    ).any { hay.contains(it) }

    private fun screenRec(e: IslandEngine, sbn: StatusBarNotification, n: Notification, chrono: Boolean) {
        if (!IslandBus.on(IslandType.REC_SCREEN)) return
        val existed = e.has(IslandType.REC_SCREEN)
        val a = e.obtain(IslandType.REC_SCREEN)
        a.key = sbn.key; a.src = "notif"; a.pkg = sbn.packageName
        a.title = "Perekaman layar"
        val w = n.`when`
        val el = SystemClock.elapsedRealtime()
        if (chrono && w > 0L) a.baseMs = el - (System.currentTimeMillis() - w).coerceAtLeast(0L)
        else if (!existed) a.baseMs = el
        mapActions(a, n, listOf("stop" to rx("stop|hentikan|berhenti|selesai|finish|end")))
        if (!a.actions.containsKey("stop")) n.actions?.lastOrNull()?.actionIntent?.let { a.actions["stop"] = it }
        e.commit(a, !existed)
    }

    // ---- navigasi

    private fun isNav(pkg: String, cat: String) = cat == Notification.CATEGORY_NAVIGATION ||
            listOf("google.android.apps.maps", "waze", "here.app.maps", "mapbox", "osmand", "tomtom", "sygic", "mapsme").any { pkg.contains(it) }

    private fun nav(ctx: Context, e: IslandEngine, sbn: StatusBarNotification, n: Notification, title: String, text: String, sub: String) {
        if (!IslandBus.on(IslandType.NAV)) return
        var instruction = title
        var dist = ""
        var eta = sub
        if (DIST.containsMatchIn(title) && text.isNotEmpty()) { dist = title; instruction = text }
        else if (DIST.containsMatchIn(text)) dist = text
        else if (ETA.containsMatchIn(title) && text.isNotEmpty()) { if (eta.isEmpty()) eta = title; instruction = text }
        if (eta.isEmpty()) eta = listOf(text, title).firstOrNull { it !== instruction && ETA.containsMatchIn(it) }.orEmpty()
        val existed = e.has(IslandType.NAV)
        val a = e.obtain(IslandType.NAV)
        a.key = sbn.key; a.src = "notif"; a.pkg = sbn.packageName
        a.title = instruction.ifEmpty { title }
        a.sub = dist
        a.text = eta
        a.short = ETA.find(eta.ifEmpty { "$title $text" })?.value ?: dist
        val ic = iconBmp(ctx, n.getLargeIcon())
        if (ic != null) { a.art = ic; a.artMask = isMask(ic) }
        a.open = n.contentIntent
        e.commit(a, !existed)
    }

    // ---- unduhan

    private fun isDownload(pkg: String, hay: String): Boolean {
        if (hay.contains("upload") || hay.contains("unggah") || hay.contains("mengunggah")) return false
        return pkg.contains("providers.downloads") || pkg.contains("documentsui") ||
                hay.contains("download") || hay.contains("unduh") || hay.contains("mengunduh")
    }

    private fun download(ctx: Context, e: IslandEngine, sbn: StatusBarNotification, n: Notification, title: String, text: String, p: Int, max: Int) {
        if (!IslandBus.on(IslandType.DOWNLOAD)) return
        val existed = e.has(IslandType.DOWNLOAD)
        val a = e.obtain(IslandType.DOWNLOAD)
        a.key = sbn.key; a.src = "notif"; a.pkg = sbn.packageName
        a.title = title
        a.text = text
        a.progress = (p.toFloat() / max).coerceIn(0f, 1f)
        a.done = false; a.endAt = 0L
        a.open = n.contentIntent
        mapActions(a, n, listOf("cancel" to rx("cancel|batal|hentikan|stop")))
        e.commit(a, !existed)
    }

    private fun finishDownload(e: IslandEngine, a: Act) {
        a.done = true; a.progress = 1f; a.endAt = up() + 2600L
        e.commit(a, false)
    }

    // ---- pesan

    private val msgPkgs = setOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "com.google.android.apps.messaging",
        "com.facebook.orca", "org.thoughtcrime.securesms", "jp.naver.line.android", "com.samsung.android.messaging", "com.android.mms")
    private var lastMsg = ""
    private var lastMsgAt = 0L
    private var suppressKey = ""
    private var suppressUntil = 0L

    private fun replyOf(n: Notification): Pair<PendingIntent, android.app.RemoteInput>? {
        val list = n.actions ?: return null
        var best: Pair<PendingIntent, android.app.RemoteInput>? = null
        for (ac in list) {
            val pi = ac.actionIntent ?: continue
            val ris = ac.remoteInputs ?: continue
            val ri = ris.firstOrNull { it.allowFreeFormInput } ?: continue
            val t = ac.title?.toString()?.lowercase().orEmpty()
            if (best == null || t.contains("reply") || t.contains("balas")) best = pi to ri
        }
        return best
    }

    /** semua aplikasi: kategori pesan, gaya MessagingStyle, atau notifikasi yang punya tombol balas */
    private fun isMessage(pkg: String, cat: String, ex: android.os.Bundle, n: Notification): Boolean =
        cat == Notification.CATEGORY_MESSAGE || pkg in msgPkgs ||
                ex.getString(Notification.EXTRA_TEMPLATE)?.contains("MessagingStyle") == true || replyOf(n) != null

    private fun scaled(b: Bitmap?): Bitmap? {
        b ?: return null
        return if (b.width > 720) Bitmap.createScaledBitmap(b, 720, (720f * b.height / b.width).toInt().coerceAtLeast(1), true) else b
    }

    private fun loadUri(ctx: Context, uri: android.net.Uri, done: (Bitmap?) -> Unit) {
        Thread {
            val bm = runCatching {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                var ss = 1
                while (o.outWidth / ss > 1440) ss *= 2
                val o2 = android.graphics.BitmapFactory.Options().apply { inSampleSize = ss }
                ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o2) }
            }.getOrNull()
            h.post { done(scaled(bm)) }
        }.start()
    }

    private fun message(ctx: Context, e: IslandEngine, sbn: StatusBarNotification, n: Notification, title: String, text: String) {
        if (!IslandBus.on(IslandType.MESSAGE) || !IslandBus.screenOn) return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (title.isEmpty() || sbn.packageName == IslandBus.fgPkg) return
        val now = up()
        if (sbn.key == suppressKey && now < suppressUntil) return
        val sig = sbn.key + "|" + text
        if (sig == lastMsg && now - lastMsgAt < 3000L) return
        lastMsg = sig; lastMsgAt = now
        val ex = n.extras
        val existed = e.has(IslandType.MESSAGE)
        val a = e.obtain(IslandType.MESSAGE)
        val keep = existed && a.held && a.key == sbn.key   // user sedang membaca/membalas: jangan reset
        if (!keep) { a.held = false; a.full = false; a.pic = null; a.stage = 0 }
        a.key = sbn.key; a.src = "notif"; a.pkg = sbn.packageName
        a.title = title
        a.text = text
        a.art = iconBmp(ctx, n.getLargeIcon())
        a.appIcon = appIcon(ctx, sbn.packageName)
        a.open = n.contentIntent
        val label = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault("")
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(if (n.`when` > 0L) n.`when` else System.currentTimeMillis()))
        a.sub = if (label.isNotEmpty()) "$label • $time" else time
        val rp = replyOf(n)
        a.replyIntent = rp?.first; a.replyRi = rp?.second

        // riwayat pesan terakhir (isi lengkap)
        var lastImg: android.net.Uri? = null
        val hist = ArrayList<String>()
        runCatching {
            val arr = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (arr != null) {
                val ms = Notification.MessagingStyle.Message.getMessagesFromBundleArray(arr)
                for (mm in ms.takeLast(4)) {
                    val t = mm.text?.toString().orEmpty()
                    val who = mm.senderPerson?.name?.toString().orEmpty()
                    val isImg = mm.dataUri != null && (mm.dataMimeType?.startsWith("image") == true)
                    if (isImg) lastImg = mm.dataUri
                    val body = if (t.isNotEmpty()) t else if (isImg) "[Gambar]" else ""
                    if (body.isEmpty()) continue
                    hist.add(if (who.isNotEmpty() && who != title) "$who: $body" else body)
                }
            }
        }
        a.lines = if (hist.isNotEmpty()) hist else listOf(text)
        if (hist.isNotEmpty() && text.isNotEmpty() && hist.last().endsWith(text).not() && !keep) a.lines = hist + text

        // gambar kiriman: BigPicture, atau gambar di MessagingStyle
        var pic: Bitmap? = null
        runCatching { pic = scaled(ex.getParcelable<Bitmap>(Notification.EXTRA_PICTURE)) }
        if (pic == null && Build.VERSION.SDK_INT >= 31) {
            runCatching { pic = scaled(iconBmp(ctx, ex.getParcelable<Icon>(Notification.EXTRA_PICTURE_ICON))) }
        }
        if (pic != null) a.pic = pic
        else if (lastImg != null) {
            val key = sbn.key
            loadUri(ctx, lastImg!!) { bm ->
                val cur = e.acts.firstOrNull { it.type == IslandType.MESSAGE && it.key == key }
                if (cur != null && bm != null) { cur.pic = bm; e.commit(cur, false) }
            }
        }

        if (!keep) { a.exp = true; a.collapseAt = now + 5000L; a.endAt = now + 9000L }
        e.commit(a, !keep)
    }

    /** kirim balasan lewat RemoteInput milik notifikasi aplikasi asal (berlaku untuk semua aplikasi) */
    fun sendReply(ctx: Context, a: Act, text: String) {
        val pi = a.replyIntent
        val ri = a.replyRi
        if (pi != null && ri != null) {
            runCatching {
                val intent = android.content.Intent()
                val b = android.os.Bundle()
                b.putCharSequence(ri.resultKey, text)
                android.app.RemoteInput.addResultsToIntent(arrayOf(ri), intent, b)
                if (Build.VERSION.SDK_INT >= 28) android.app.RemoteInput.setResultsSource(intent, android.app.RemoteInput.SOURCE_FREE_FORM_INPUT)
                pi.send(ctx, 0, intent)
            }
        }
        suppressKey = a.key; suppressUntil = up() + 6000L
    }

    fun onRemoved(ctx: Context, sbn: StatusBarNotification) {
        val e = eng() ?: return
        val a = e.acts.firstOrNull { it.key == sbn.key && it.src == "notif" } ?: return
        when (a.type) {
            IslandType.CALL_IN, IslandType.CALL, IslandType.TIMER, IslandType.STOPWATCH,
            IslandType.REC_SCREEN, IslandType.NAV -> e.end(a.type)
            IslandType.DOWNLOAD -> if (a.progress >= 0.97f) finishDownload(e, a) else e.end(a.type)
            else -> Unit
        }
    }

    // ------------------------------------------------------------------ musik

    private val ctrlCbs = HashMap<MediaController, MediaController.Callback>()
    private var msListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var appCtx: Context? = null

    fun attachMedia(ctx: Context, comp: ComponentName) {
        appCtx = ctx.applicationContext
        val msm = ctx.getSystemService(MediaSessionManager::class.java) ?: return
        val ls = MediaSessionManager.OnActiveSessionsChangedListener { list -> setControllers(ctx, list.orEmpty()) }
        msListener = ls
        runCatching { msm.addOnActiveSessionsChangedListener(ls, comp, h) }
        runCatching { setControllers(ctx, msm.getActiveSessions(comp)) }
    }

    fun detachMedia(ctx: Context) {
        runCatching { msListener?.let { ctx.getSystemService(MediaSessionManager::class.java)?.removeOnActiveSessionsChangedListener(it) } }
        msListener = null
        for ((c, cb) in ctrlCbs) runCatching { c.unregisterCallback(cb) }
        ctrlCbs.clear()
        eng()?.end(IslandType.MUSIC)
    }

    private fun setControllers(ctx: Context, list: List<MediaController>) {
        for ((c, cb) in ctrlCbs) runCatching { c.unregisterCallback(cb) }
        ctrlCbs.clear()
        for (c in list) {
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) { refreshMusic(ctx) }
                override fun onMetadataChanged(metadata: MediaMetadata?) { refreshMusic(ctx) }
                override fun onSessionDestroyed() { refreshMusic(ctx) }
            }
            runCatching { c.registerCallback(cb, h); ctrlCbs[c] = cb }
        }
        refreshMusic(ctx)
    }

    fun refreshMusic(ctx: Context) {
        val e = eng() ?: return
        if (!IslandBus.on(IslandType.MUSIC)) { e.end(IslandType.MUSIC); return }
        val cs = ctrlCbs.keys.toList()
        val c = cs.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: cs.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED && it.metadata != null }
        val md = c?.metadata
        if (c == null || md == null) { e.end(IslandType.MUSIC); return }
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        if (title.isEmpty()) { e.end(IslandType.MUSIC); return }
        val st = c.playbackState
        val existed = e.has(IslandType.MUSIC)
        val a = e.obtain(IslandType.MUSIC)
        val changed = existed && a.title != title
        a.src = "media"; a.pkg = c.packageName.orEmpty(); a.ctrl = c
        a.title = title
        a.text = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val bm = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (bm !== a.art) { a.art = bm; a.accent = if (bm != null) dominant(bm) else 0 }
        a.durMs = md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        a.playing = st?.state == PlaybackState.STATE_PLAYING
        a.posMs = st?.position?.coerceAtLeast(0L) ?: 0L
        a.posAt = st?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime()
        a.speed = st?.playbackSpeed ?: 1f
        a.endAt = if (a.playing) 0L else up() + 9000L
        if (changed && a.playing) { a.exp = true; a.collapseAt = up() + 3200L }
        a.open = c.sessionActivity
        e.commit(a, false)
    }

    // ------------------------------------------------------------------ headset, senyap, rekam suara

    fun ringer(mode: Int) {
        val e = eng() ?: return
        if (!IslandBus.on(IslandType.SILENT)) return
        val a = e.obtain(IslandType.SILENT)
        a.src = "sys"; a.ringer = mode; a.exp = false; a.endAt = up() + 2300L
        e.commit(a, true)
    }

    private fun batteryOf(dev: BluetoothDevice): Int =
        (runCatching { dev.javaClass.getMethod("getBatteryLevel").invoke(dev) as Int }.getOrDefault(-1)).let { if (it in 0..100) it else -1 }

    fun headset(ctx: Context, dev: BluetoothDevice?) {
        dev ?: return
        val e = eng() ?: return
        if (!IslandBus.on(IslandType.AIRPODS)) return
        var name = ""
        var cls = -1
        runCatching { name = dev.name.orEmpty() }
        runCatching { cls = dev.bluetoothClass?.deviceClass ?: -1 }
        val audio = cls == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES || cls == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
                cls == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
                Regex("airpods|buds|pods|headset|headphone|earphone|earbud|wh-|wf-", RegexOption.IGNORE_CASE).containsMatchIn(name)
        if (!audio) {
            if (name.isEmpty() && cls == -1) {
                // izin Bluetooth belum diberikan: pastikan lewat status audio
                h.postDelayed({
                    val am = ctx.getSystemService(AudioManager::class.java)
                    if (am != null && runCatching { am.isBluetoothA2dpOn }.getOrDefault(false)) show(e, "Headset", "", -1)
                }, 1400L)
            }
            return
        }
        show(e, name.ifEmpty { "Headset" }, if (cls == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES && !name.contains("pods", true)) "hp" else "", batteryOf(dev))
        for (d in longArrayOf(1500L, 4000L)) h.postDelayed({
            val b = batteryOf(dev)
            e.acts.firstOrNull { it.type == IslandType.AIRPODS }?.let { if (b >= 0 && b != it.battery) { it.battery = b; e.commit(it, false) } }
        }, d)
    }

    private fun show(e: IslandEngine, name: String, kind: String, battery: Int) {
        val a = e.obtain(IslandType.AIRPODS)
        a.src = "sys"; a.title = name; a.sub = kind; a.battery = battery
        val now = up()
        a.exp = true; a.collapseAt = now + 3600L; a.endAt = now + 6500L
        e.commit(a, true)
    }

    private var recCb: AudioManager.AudioRecordingCallback? = null

    fun startVoiceWatch(ctx: Context) {
        if (recCb != null) return
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        val cb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                val e = eng() ?: return
                val active = configs.any { c ->
                    val s = c.clientAudioSource
                    (s == MediaRecorder.AudioSource.MIC || s == MediaRecorder.AudioSource.CAMCORDER ||
                            s == MediaRecorder.AudioSource.UNPROCESSED || s == MediaRecorder.AudioSource.DEFAULT) &&
                            !(Build.VERSION.SDK_INT >= 29 && c.isClientSilenced)
                }
                if (active && !e.has(IslandType.CALL) && IslandBus.on(IslandType.REC_VOICE)) {
                    val existed = e.has(IslandType.REC_VOICE)
                    val a = e.obtain(IslandType.REC_VOICE)
                    a.src = "sys"; a.title = "Perekaman suara"
                    if (!existed) a.baseMs = SystemClock.elapsedRealtime()
                    e.commit(a, !existed)
                } else e.end(IslandType.REC_VOICE)
            }
        }
        recCb = cb
        runCatching { am.registerAudioRecordingCallback(cb, h) }
    }

    fun stopVoiceWatch(ctx: Context) {
        val cb = recCb ?: return
        runCatching { ctx.getSystemService(AudioManager::class.java)?.unregisterAudioRecordingCallback(cb) }
        recCb = null
    }

    // ------------------------------------------------------------------ demo

    fun demo(ctx: Context, e: IslandEngine, t: IslandType) {
        val now = up()
        val el = SystemClock.elapsedRealtime()
        val a = e.obtain(t)
        a.src = "demo"; a.actions.clear(); a.onAction = null; a.pkg = ""; a.endAt = now + 16000L; a.collapseAt = 0L
        when (t) {
            IslandType.CALL_IN -> { a.title = "Feng"; a.sub = "Panggilan masuk"; a.exp = true; a.collapseAt = now + 9000L; a.endAt = now + 14000L }
            IslandType.CALL -> { a.title = "Feng"; a.baseMs = el - 8000L; a.exp = false }
            IslandType.AIRPODS -> { a.title = "AirPods Pro"; a.battery = 82; a.sub = ""; a.exp = true; a.collapseAt = now + 3600L; a.endAt = now + 6500L }
            IslandType.MESSAGE -> {
                a.title = "Yumi Inaba"; a.text = "Bisa bawakan charger, hand sanitizer, dan lip balm ke tenda VIP?"
                a.sub = "WhatsApp • 09:14"; a.held = false; a.full = false
                a.lines = listOf("Hai, aku baru selesai photoshoot", "Bisa bawakan charger, hand sanitizer, dan lip balm ke tenda VIP?")
                val bm = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888)
                val cv = Canvas(bm)
                val pt = android.graphics.Paint()
                pt.shader = android.graphics.LinearGradient(0f, 0f, 480f, 300f, Color.parseColor("#6E5BD9"), Color.parseColor("#2FB67C"), android.graphics.Shader.TileMode.CLAMP)
                cv.drawRect(0f, 0f, 480f, 300f, pt)
                a.pic = bm
                a.exp = true; a.collapseAt = now + 6000L; a.endAt = now + 12000L
            }
            IslandType.SILENT -> { a.ringer = if (a.ringer == 0) 2 else 0; a.exp = false; a.endAt = now + 2300L }
            IslandType.CHARGE -> { a.pct = 87; a.red = false; a.exp = false; a.endAt = now + 3000L }
            IslandType.TIMER -> { a.countDown = true; a.totalMs = 180000L; a.baseMs = el + 171000L; a.pausedMs = -1L; a.exp = true; a.collapseAt = now + 7000L }
            IslandType.STOPWATCH -> { a.countDown = false; a.baseMs = el - 12000L; a.pausedMs = -1L; a.exp = false }
            IslandType.NAV -> {
                a.sub = "Dalam 20 m"; a.title = "Belok kiri ke Church St"; a.text = "7 mnt • 2,3 km"; a.short = "7 mnt"
                a.art = null; a.exp = true; a.collapseAt = now + 5000L
            }
            IslandType.REC_SCREEN -> { a.title = "Perekaman layar"; a.baseMs = el - 4000L; a.exp = false }
            IslandType.REC_VOICE -> { a.title = "Perekaman suara"; a.baseMs = el; a.exp = false }
            IslandType.DOWNLOAD -> {
                a.title = "iOS27-SystemUI.zip"; a.text = "Mengunduh"; a.progress = 0f; a.done = false; a.exp = true; a.collapseAt = now + 6500L; a.endAt = 0L
                val step = object : Runnable {
                    override fun run() {
                        if (!e.has(IslandType.DOWNLOAD) || a.src != "demo") return
                        a.progress = (a.progress + 0.018f).coerceAtMost(1f)
                        if (a.progress >= 1f) { a.done = true; a.endAt = up() + 2500L; e.commit(a, false) }
                        else { e.commit(a, false); h.postDelayed(this, 90L) }
                    }
                }
                h.postDelayed(step, 400L)
            }
            IslandType.MUSIC -> {
                a.title = "Entropy"; a.text = "Beach Bunny"; a.durMs = 221000L; a.posMs = 170000L; a.posAt = el; a.speed = 1f
                a.playing = true; a.accent = Color.parseColor("#FF5E87"); a.exp = true; a.collapseAt = now + 6000L; a.endAt = now + 22000L
            }
        }
        e.commit(a, true)
    }
}
