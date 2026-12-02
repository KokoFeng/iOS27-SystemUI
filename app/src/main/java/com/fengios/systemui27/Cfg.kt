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
}
