package com.fengios.systemui27

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.security.MessageDigest

/**
 * Pemeriksaan keaslian aplikasi.
 * Aplikasi dianggap dimodifikasi bila: nama paket berubah, ditandatangani kunci lain
 * (hash sertifikat tidak cocok dengan build resmi), dibuat debuggable, atau teks kredit diubah.
 */
object Guard {
    private const val PKG = "com.fengios.systemui27"
    private const val CREDIT = "This app was made by Feng iOS on Droid"

    @Volatile
    private var last = 0L
    @Volatile
    private var result = true

    fun ok(ctx: Context, force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - last < 20_000L) return result
        result = check(ctx)
        last = now
        return result
    }

    private fun hex(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02x", x))
        return sb.toString()
    }

    private fun check(ctx: Context): Boolean {
        try {
            if (ctx.packageName != PKG) return false
            if (ctx.getString(R.string.credit) != CREDIT) return false
            val want = BuildConfig.CERT_SHA256.trim().lowercase()
            if (want.isEmpty()) return true // build developer (tanpa kunci resmi)
            if (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) return false
            val pi = ctx.packageManager.getPackageInfo(PKG, PackageManager.GET_SIGNING_CERTIFICATES)
            val si = pi.signingInfo ?: return false
            if (si.hasMultipleSigners()) return false
            val certs = si.apkContentsSigners
            if (certs.size != 1) return false
            val got = hex(MessageDigest.getInstance("SHA-256").digest(certs[0].toByteArray()))
            return got == want
        } catch (_: Throwable) {
            return false
        }
    }
}
