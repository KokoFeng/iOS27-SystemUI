package com.fengios.systemui27

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Mesin Dynamic Island: mengelola daftar aktivitas, memilih yang utama (compact/expanded) dan yang kedua (minimal),
 * menganimasikan ukuran + posisi dengan pegas fisik, serta transisi antaraktivitas.
 * Digambar oleh StatusBarView; sentuhan diteruskan oleh IslandTouchController.
 */
class IslandEngine(private val v: View, font: Typeface) {
    private val d = v.resources.displayMetrics.density
    private fun dp(x: Float) = x * d
    private fun sm(x: Float) = x.coerceIn(0f, 1f)

    val acts = ArrayList<Act>()
    private var main: Act? = null
    private var side: Act? = null
    private var pinned: Act? = null
    private var shown: Act? = null
    private var prev: Act? = null
    private var sideShown: Act? = null
    private var xf = 1f
    private var seqN = 0L

    private val sw = Sp(0f)
    private val sh = Sp(0f)
    private val sideP = Sp(0f, 0.7f, 17f)
    private val press = Sp(1f, 0.55f, 26f)
    private var inited = false
    private var dirty = true
    private var lastT = 0L

    private var gW = 0f
    private var gTop = 0f
    private var gH = 0f
    private var gIW = 0f

    fun islandH() = gH

    /** ukuran island saat ini (px), dipakai status bar agar jam/ikon bergeser sinkron */
    var curW = 0f
    var curH = 0f
    var sideExtra = 0f
    var elementFade = 1f

    var needH = 0
    var onNeedH: ((Int) -> Unit)? = null
    var touchRect: RectF? = null
    var onTouchRect: ((RectF?) -> Unit)? = null

    /** menggambar isi pengisian daya (dipasang StatusBarView supaya tampilan lama tetap sama) */
    var chargeDraw: ((Canvas, Act, Float, Float, Float, Float, Float) -> Unit)? = null

    /** balas pesan: jendela input dibuka oleh service */
    var onReplyOpen: ((Act, RectF) -> Unit)? = null
    var onReplyClose: (() -> Unit)? = null
    private var replyAct: Act? = null

    fun cancelReply() {
        if (replyAct != null) { replyAct = null; onReplyClose?.invoke() }
    }

    fun finishReply(a: Act) {
        replyAct = null
        acts.remove(a); dirty = true
        onReplyClose?.invoke()
        v.invalidate()
    }

    fun isReplying(a: Act) = replyAct === a

    /** menutup aktivitas oleh user: pesan dihapus dari island, lainnya kembali ke compact */
    private fun dismiss(a: Act) {
        cancelReply()
        if (a.type == IslandType.MESSAGE) { acts.remove(a); dirty = true; v.invalidate() } else setExpanded(a, false)
    }

    /** true = koordinat sentuh lokal view (pratinjau di aplikasi); false = koordinat layar (jendela sentuh sistem) */
    var local = false

    val regions = ArrayList<Region>()
    private val painter = IslandPainter(v.context, font, this)
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val mainB = RectF()
    private val sideB = RectF()
    private var sideOn = false

    // ------------------------------------------------------------------ API sumber data

    fun obtain(t: IslandType): Act = acts.firstOrNull { it.type == t } ?: Act(t)

    fun has(t: IslandType) = acts.any { it.type == t }

    fun commit(a: Act, restart: Boolean = false) {
        if (!IslandBus.on(a.type)) { end(a.type); return }
        val now = SystemClock.uptimeMillis()
        if (!acts.contains(a)) {
            a.seq = ++seqN; a.startedAt = now; acts.add(a)
        } else if (restart) {
            a.startedAt = now; a.seq = ++seqN
        }
        dirty = true
        v.invalidate()
        if (a.type == IslandType.CALL_IN || a.type == IslandType.CALL) IslandBus.callSync?.invoke()
    }

    fun end(t: IslandType) {
        if (acts.removeAll { it.type == t }) { dirty = true; v.invalidate() }
        if (t == IslandType.CALL_IN || t == IslandType.CALL) IslandBus.callSync?.invoke()
    }

    fun clear() {
        acts.clear(); pinned = null; dirty = true; v.invalidate()
    }

    fun setExpanded(a: Act, e: Boolean) {
        if (!a.type.canExpand) return
        a.exp = e; a.collapseAt = 0L
        if (e) { a.held = true; if (a.type == IslandType.MESSAGE) a.endAt = 0L }
        dirty = true; v.invalidate()
    }

    // ------------------------------------------------------------------ logika

    private fun housekeep(now: Long) {
        val it = acts.iterator()
        while (it.hasNext()) {
            val a = it.next()
            if (a.endAt in 1..now) { it.remove(); dirty = true; if (a.type == IslandType.CALL_IN || a.type == IslandType.CALL) IslandBus.callSync?.invoke() }
        }
        for (a in acts) if (a.exp && a.collapseAt in 1..now) { a.exp = false; a.collapseAt = 0L; dirty = true }
        pinned?.let { if (!acts.contains(it)) { pinned = null; dirty = true } }
    }

    private fun pick() {
        val sorted = acts.sortedWith(compareByDescending<Act> { it.type.prio }.thenByDescending { it.seq })
        val m = pinned?.takeIf { acts.contains(it) } ?: sorted.firstOrNull()
        main = m
        side = sorted.firstOrNull { it !== m }
    }

    private fun compW(a: Act): Float {
        val room = (gW - gIW) / 2f - dp(12f)
        return gIW + 2f * min(dp(painter.wing(a)), max(0f, room))
    }

    private fun expW(): Float = min(gW - dp(24f), dp(366f))

    private fun contentVisible() = curW > gIW + dp(8f) || curH > gH + dp(4f)

    private fun retarget() {
        pick()
        val m = main
        replyAct?.let { if (m !== it || !it.exp) { replyAct = null; onReplyClose?.invoke() } }
        if (m !== shown && m != null) {
            if (shown != null && contentVisible()) { prev = shown; xf = 0f } else { prev = null; xf = 1f }
            shown = m
        }
        val mExp = m != null && m.exp && m.type.canExpand
        val tw: Float
        val th: Float
        if (m == null) { tw = gIW; th = gH }
        else if (mExp) { tw = max(expW(), compW(m)); th = painter.expHeight(m, gH, expW()) }
        else { tw = compW(m); th = gH + dp(1.5f) }

        if (tw != sw.tgt || th != sh.tgt) {
            val growing = tw > sw.v + 1f || th > sh.v + 1f
            val tall = th - sh.v > dp(20f)
            val z = if (tall) 0.68f else if (growing) 0.62f else 0.9f
            val w = if (tall) 15f else if (growing) 16f else 18f
            sw.z = z; sw.w = w; sh.z = z; sh.w = w
            sw.tgt = tw; sh.tgt = th
        }
        if (main == null && shown == null) { sw.set(tw); sh.set(th) }

        sideP.tgt = if (side != null && !mExp) 1f else 0f
        if (side != null) sideShown = side

        // area sentuh (ukuran akhir)
        val l = (gW - tw) / 2f
        mainB.set(l, gTop - dp(1f), l + tw, gTop + th + dp(1f))
        sideOn = side != null && !mExp
        val tr: RectF?
        if (m == null) tr = null
        else {
            val r = RectF(mainB)
            if (sideOn) {
                val rr = gH / 2f
                val cx = min(mainB.right + dp(8f) + rr, gW - dp(6f) - rr)
                sideB.set(cx - rr, gTop, cx + rr, gTop + gH)
                r.union(sideB)
            }
            r.inset(-dp(3f), -dp(3f))
            tr = r
        }
        val old = touchRect
        if ((old == null) != (tr == null) || (old != null && tr != null &&
                    (abs(old.left - tr.left) > 1f || abs(old.right - tr.right) > 1f || abs(old.bottom - tr.bottom) > 1f || abs(old.top - tr.top) > 1f))) {
            touchRect = tr
            val cb = onTouchRect
            v.post { cb?.invoke(tr) }
        }
    }

    private fun liveOf(a: Act?, now: Long): Int {
        if (a == null) return 0
        if (now - a.startedAt < 1800L) return 2
        return when (a.type) {
            IslandType.MUSIC -> if (a.playing) 2 else 0
            IslandType.CALL, IslandType.CALL_IN, IslandType.REC_VOICE, IslandType.REC_SCREEN, IslandType.SILENT -> 2
            IslandType.TIMER, IslandType.STOPWATCH -> 1
            else -> 0
        }
    }

    /** menggambar island + aktivitas. Mengembalikan true bila masih perlu frame berikutnya. */
    fun draw(c: Canvas, w: Float, iTop: Float, iH: Float, iW: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        if (w != gW || iTop != gTop || iH != gH || iW != gIW) {
            gW = w; gTop = iTop; gH = iH; gIW = iW; dirty = true
            if (!inited) { sw.set(iW); sh.set(iH); inited = true }
        }
        val dt = if (lastT == 0L) 0.016f else ((now - lastT) / 1000f).coerceIn(0.001f, 0.05f)
        lastT = now
        housekeep(now)
        if (dirty) { dirty = false; retarget() }

        var moving = sw.step(dt)
        if (sh.step(dt)) moving = true
        if (sideP.step(dt)) moving = true
        if (press.step(dt)) moving = true
        if (xf < 1f) { xf = min(1f, xf + dt / 0.30f); moving = true }

        curW = max(sw.v, iW * 0.9f)
        curH = max(sh.v, iH * 0.9f)
        val l = (w - curW) / 2f
        val t = iTop - min(max(0f, curH - iH), dp(1.5f)) / 2f
        val r = l + curW
        val b = t + curH
        val rad = min(curH / 2f, dp(46f))

        val sa = shown
        val expP = sm((curH - iH * 1.15f) / (dp(70f) - iH * 1.15f))
        val grow = if (sa != null) sm((curW - iW) / max(1f, compW(sa) - iW)) else 0f
        elementFade = 1f - sm(expP * 1.8f)

        if (main == null && sa != null && grow < 0.02f && expP < 0.02f) { shown = null; prev = null }
        regions.clear()

        // bubble minimal (aktivitas kedua)
        val sp = sideP.v
        val sideAct = sideShown
        sideExtra = max(0f, sp) * (iH + dp(8f))
        if (sideAct != null && sp > 0.01f) {
            val rr = iH / 2f
            var cx = (r - rr) + ((r + dp(8f) + rr) - (r - rr)) * min(sp, 1.15f)
            cx = min(cx, w - dp(6f) - rr)
            val cy = iTop + iH / 2f
            val sc = sp.coerceIn(0f, 1.08f)
            bp.color = Color.BLACK; bp.alpha = 255
            c.drawCircle(cx, cy, rr * sc, bp)
            val a = sm(sp * 1.5f - 0.5f)
            if (a > 0.01f) painter.minimal(c, sideAct, cx, cy, rr * sc, a)
        }
        if (side == null && sp <= 0.01f) sideShown = null

        c.save()
        if (press.v != 1f) c.scale(press.v, press.v, (l + r) / 2f, (t + b) / 2f)
        bp.color = Color.BLACK; bp.alpha = 255
        c.drawRoundRect(l, t, r, b, rad, rad, bp)

        if (sa != null) {
            shape.rewind(); shape.addRoundRect(l, t, r, b, rad, rad, Path.Direction.CW)
            c.save(); c.clipPath(shape)
            val pv = prev
            if (pv != null && xf < 1f) layer(c, pv, l, t, r, b, 1f - xf, expP, grow, now, false)
            layer(c, sa, l, t, r, b, if (pv != null) xf else 1f, expP, grow, now, true)
            c.restore()
        }
        c.restore()

        // jendela sentuh / tinggi jendela
        val big = sa != null && (main?.let { it.exp && it.type.canExpand } == true || curH > iH * 1.35f)
        val wantH = if (big) (gTop + max(curH, sh.tgt) + dp(12f)).toInt() else 0
        if (wantH != needH) {
            needH = wantH
            val cb = onNeedH
            v.post { cb?.invoke(wantH) }
        }

        var mode = if (moving) 2 else 0
        mode = max(mode, liveOf(sa, now))
        if (sideAct != null) mode = max(mode, liveOf(sideAct, now))
        if (mode == 2) v.postInvalidateOnAnimation()
        else if (mode == 1) v.postInvalidateDelayed(200)
        else {
            var wake = Long.MAX_VALUE
            for (a in acts) {
                if (a.endAt > now) wake = min(wake, a.endAt - now)
                if (a.exp && a.collapseAt > now) wake = min(wake, a.collapseAt - now)
            }
            if (wake != Long.MAX_VALUE) v.postInvalidateDelayed(wake + 16)
        }
        return false
    }

    private fun layer(c: Canvas, a: Act, l: Float, t: Float, r: Float, b: Float, wgt: Float, expP: Float, grow: Float, now: Long, live: Boolean) {
        if (wgt <= 0.01f) return
        val aGrow = sm((grow - 0.45f) / 0.55f)
        val ac = (1f - sm(expP * 2.4f)) * aGrow * wgt
        if (ac > 0.01f) {
            if (a.type == IslandType.CHARGE) {
                val cb = chargeDraw
                if (cb != null) {
                    val sc = 0.78f + 0.22f * ac
                    cb(c, a, l, r, (t + b) / 2f, ac, sc)
                }
            } else painter.compact(c, a, l, t, r, b, ac, now)
        }
        if (a.type.canExpand) {
            val ae = sm((expP - 0.55f) / 0.45f) * wgt
            if (ae > 0.01f) painter.expanded(c, a, l, t, r, b, ae, now, live && wgt > 0.6f)
        }
    }

    // ------------------------------------------------------------------ sentuhan

    private var downX = 0f
    private var downY = 0f
    private var downIn = 0
    private var downId: String? = null
    private var moved = false
    private var longFired = false
    private val longRun = Runnable {
        if (downIn == 1 && !moved && downId == null) {
            longFired = true
            haptic()
            main?.let { if (it.type.canExpand && !it.exp) setExpanded(it, true) }
        }
    }

    private fun haptic() {
        runCatching { v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }
    }

    private fun resetTouch() {
        v.removeCallbacks(longRun)
        press.tgt = 1f
        downIn = 0; downId = null
        v.invalidate()
    }

    fun touch(e: MotionEvent): Boolean {
        val x = if (local) e.x else e.rawX
        val y = if (local) e.y else e.rawY
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; moved = false; longFired = false; downId = null
                downIn = when {
                    sideOn && sideShown != null && sideB.contains(x, y) -> 2
                    main != null && mainB.contains(x, y) -> 1
                    else -> 0
                }
                if (downIn == 0) return false
                if (downIn == 1) downId = regions.firstOrNull { it.r.contains(x, y) }?.id
                if (downId == null) { press.tgt = 0.972f; v.invalidate() }
                v.postDelayed(longRun, 380)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (downIn == 0) return false
                if (abs(x - downX) > dp(10f) || abs(y - downY) > dp(10f)) { moved = true; v.removeCallbacks(longRun); press.tgt = 1f; v.invalidate() }
                val m = main
                if (downIn == 1 && m != null && m.exp && downY - y > dp(26f)) {
                    dismiss(m); haptic(); resetTouch(); downIn = 0
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val was = downIn
                val id = downId
                val ok = !moved && !longFired
                resetTouch()
                if (was == 0 || !ok) return was != 0
                if (was == 2) { pinned = side ?: sideShown; haptic(); dirty = true; v.invalidate(); return true }
                val m = main ?: return true
                if (id != null) { action(m, id, x); return true }
                if (m.type == IslandType.MESSAGE && m.exp && m.stage == 0) {
                    // ketuk pertama pada banner: buka isi lengkap, lalu kolom balas
                    haptic(); m.stage = 1; m.held = true; m.endAt = 0L; m.collapseAt = 0L
                    dirty = true; v.invalidate()
                    if (m.canReply && onReplyOpen != null) {
                        v.postDelayed({
                            if (main === m && m.stage == 1 && replyAct == null) { replyAct = m; onReplyOpen?.invoke(m, RectF(mainB)) }
                        }, 320)
                    }
                    return true
                }
                if (m.exp && m.type.canExpand) { openApp(m); dismiss(m) }
                else if (m.type.canExpand) { haptic(); setExpanded(m, true) }
                else openApp(m)
                return true
            }
            MotionEvent.ACTION_CANCEL -> { resetTouch(); return true }
        }
        return downIn != 0
    }

    private fun openApp(a: Act) {
        haptic()
        if (a.type == IslandType.CALL && IslandBus.callOpen?.invoke(a) == true) return
        if (a.open != null) { runCatching { a.open!!.send() }; return }
        if (a.pkg.isEmpty()) return
        runCatching {
            val i = v.context.packageManager.getLaunchIntentForPackage(a.pkg) ?: return
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.context.startActivity(i)
        }
    }

    private fun action(a: Act, id: String, x: Float) {
        haptic()
        if (a.type == IslandType.MUSIC) {
            val tc = a.ctrl?.transportControls
            when (id) {
                "prev" -> tc?.skipToPrevious()
                "next" -> tc?.skipToNext()
                "play" -> {
                    if (a.playing) tc?.pause() else tc?.play()
                    a.posMs = a.position(); a.posAt = SystemClock.elapsedRealtime()
                    a.playing = !a.playing
                    dirty = true; v.invalidate()
                }
                "seek" -> {
                    val reg = regions.firstOrNull { it.id == "seek" }
                    if (reg != null && a.durMs > 0) {
                        val f = ((x - reg.r.left) / max(1f, reg.r.width())).coerceIn(0f, 1f)
                        tc?.seekTo((a.durMs * f).toLong())
                        a.posMs = (a.durMs * f).toLong(); a.posAt = SystemClock.elapsedRealtime()
                        v.invalidate()
                    }
                }
            }
            return
        }
        if (a.type == IslandType.MESSAGE) {
            when (id) {
                "full" -> { a.full = !a.full; a.held = true; a.endAt = 0L; cancelReply(); dirty = true; v.invalidate(); return }
                "reply" -> {
                    val open = onReplyOpen
                    if (open != null) { replyAct = a; a.held = true; a.endAt = 0L; a.collapseAt = 0L; open(a, RectF(mainB)) }
                    return
                }
            }
        }
        val pi = a.actions[id]
        if (pi != null) { runCatching { pi.send() }; return }
        a.onAction?.invoke(id)
    }

    /** dipakai pratinjau/demo: status pemutaran dari MediaController */
    fun isPlaying(state: Int) = state == PlaybackState.STATE_PLAYING
}
