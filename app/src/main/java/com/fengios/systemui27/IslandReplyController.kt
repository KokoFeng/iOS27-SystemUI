package com.fengios.systemui27

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout

/** Kolom balas yang menempel di bagian bawah island saat pesan dibuka. Memakai keyboard yang sedang aktif. */
class IslandReplyController(private val ctx: Context, private val wm: WindowManager) {
    var onSend: ((Act, String) -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    private var row: LinearLayout? = null

    private class SendBtn(ctx: Context) : View(ctx) {
        var on = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: android.graphics.Canvas) {
            val r = minOf(width, height) / 2f
            p.style = Paint.Style.FILL
            p.color = if (on) Color.parseColor("#0A84FF") else Color.parseColor("#48484A")
            c.drawCircle(width / 2f, height / 2f, r, p)
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
            p.color = Color.WHITE; p.strokeWidth = r * 0.16f
            val cx = width / 2f
            val cy = height / 2f
            c.drawLine(cx, cy + r * 0.38f, cx, cy - r * 0.38f, p)
            c.drawLine(cx - r * 0.32f, cy - r * 0.06f, cx, cy - r * 0.4f, p)
            c.drawLine(cx + r * 0.32f, cy - r * 0.06f, cx, cy - r * 0.4f, p)
        }
    }

    fun show(a: Act, r: RectF) {
        hide()
        val d = ctx.resources.displayMetrics.density
        val h = (46 * d).toInt()
        val pad = (18 * d).toInt()
        val w = (r.width() - 2 * pad).toInt()
        val box = object : LinearLayout(ctx) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) { onCancel?.invoke(); return true }
                return super.dispatchKeyEvent(e)
            }
        }
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.background = GradientDrawable().apply { setColor(Color.parseColor("#2C2C2E")); cornerRadius = h / 2f }

        val first = a.title.trim().split(' ').firstOrNull().orEmpty()
        val et = EditText(ctx)
        et.hint = "Balas $first…"
        et.setHintTextColor(Color.parseColor("#8E8E93"))
        et.setTextColor(Color.WHITE)
        et.background = null
        et.textSize = 15f
        et.maxLines = 3
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        et.setPadding((18 * d).toInt(), 0, (8 * d).toInt(), 0)
        val send = SendBtn(ctx)
        send.setOnClickListener {
            val t = et.text.toString().trim()
            if (t.isNotEmpty()) onSend?.invoke(a, t)
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { send.on = !s.isNullOrBlank(); send.invalidate() }
        })
        box.addView(et, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        val sz = (36 * d).toInt()
        box.addView(send, LinearLayout.LayoutParams(sz, sz).apply { marginEnd = (5 * d).toInt() })

        val lp = WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.x = (r.left + pad).toInt()
        lp.y = (r.bottom - pad.toFloat() * 0.9f - h).toInt()
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        runCatching { wm.addView(box, lp) }
        row = box
        et.post {
            et.requestFocus()
            runCatching { (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    fun hide() {
        val v = row ?: return
        runCatching { (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0) }
        runCatching { wm.removeView(v) }
        row = null
    }
}
