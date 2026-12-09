package com.fengios.systemui27

import android.content.Context
import android.content.SharedPreferences

class Cfg(ctx: Context) {
    val sp: SharedPreferences = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    fun i(k: String, d: Int) = sp.getInt(k, d)
    fun put(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    fun put(k: String, v: Int) = sp.edit().putInt(k, v).apply()

    val status get() = b("status", true)
    val nav get() = b("nav", true)
    val island get() = b("island", true)
    val percentInside get() = b("pctIn", true)
    val hideLandscape get() = b("hideLand", true)
    val hideOnLauncher get() = b("hideLauncher", true)
    val navCover get() = b("navCover", true)
    val hideStock get() = b("hideStock", false)

    /** 0 = transparan, 1 = warna otomatis, 2 = glass (blur) */
    val bgMode get() = i("bgMode", 1)

    /** 0 = otomatis, 1 = ikon putih, 2 = ikon hitam */
    val iconMode get() = i("iconMode", 0)

    val islandW get() = i("islandW", 126)
    val islandH get() = i("islandH", 37)
    val islandTop get() = i("islandTop", 11)
    val lineThick get() = i("lineThick", 5)
    val lineW get() = i("lineW", 134)

    // ukuran & jarak status bar
    val timeSize get() = i("timeSize", 17)      // dp
    val iconScale get() = i("iconScale", 100)   // persen
    val iconGap get() = i("iconGap", 7)         // dp antar ikon
    val timeDx get() = i("timeDx", 0)
    val iconsDx get() = i("iconsDx", 0)
    val rowDy get() = i("rowDy", 0)

    /** 0 = otomatis (gesture sendiri hanya jika sistem bukan gesture), 1 = selalu, 2 = tidak (hanya tampilan) */
    val ownGesture get() = i("ownGesture", 0)

    // jam & angka baterai
    val showTime get() = b("showTime", true)
    val batSize get() = i("batSize", 100)       // persen ukuran angka di baterai

    // ikon status tambahan (muncul hanya saat aktif)
    val showNet get() = b("showNet", true)      // teks 5G/LTE
    val icAirplane get() = b("icAirplane", true)
    val icSilent get() = b("icSilent", true)
    val icDnd get() = b("icDnd", true)
    val icBt get() = b("icBt", true)
    val icLoc get() = b("icLoc", false)
    val icVpn get() = b("icVpn", true)

    // animasi
    val anim get() = b("anim", true)
    val chargeAnim get() = b("chargeAnim", true)

    // gesture
    val gHome get() = b("gHome", true)
    val gRecents get() = b("gRecents", true)
    val gSwitch get() = b("gSwitch", true)
    val haptic get() = b("haptic", true)
    val touchAnim get() = b("touchAnim", true)
    val topGesture get() = b("topGesture", true)

    /** 0 = otomatis (hanya bila sistem bukan gesture), 1 = selalu, 2 = mati */
    val edgeBack get() = i("edgeBack", 0)

    // volume iOS 27
    val volume get() = b("volume", true)
    val volLabel get() = b("volLabel", false)
    val volTouch get() = b("volTouch", true)
    val volReal get() = b("volReal", true)       // refraksi kaca dari tangkapan layar
    val volScale get() = i("volScale", 100)      // persen ukuran
    val volY get() = i("volY", 27)               // persen tinggi layar (pusat pill)
    val volX get() = i("volX", 12)               // dp dari tepi kiri
    val volClear get() = i("volClear", 60)       // 0 = berkabut, 100 = jernih

    // AssistiveTouch
    val atouch get() = b("atouch", true)
    val atIdle get() = i("atIdle", 45)           // opasitas tombol saat diam (%)
    val atSide get() = i("atSide", 0)            // 0 = kiri, 1 = kanan
    val atY get() = i("atY", 62)                 // persen tinggi layar

    // layar panggilan penuh
    val callFull get() = b("callFull", true)
    val callLockedOnly get() = b("callLockedOnly", false)

    // panel iOS 27 (Notification Center + Control Center)
    val panels get() = b("panels", true)
}
